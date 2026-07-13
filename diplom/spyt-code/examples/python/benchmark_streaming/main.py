import argparse
import logging
import os
import time
from typing import List, Optional

import spyt  # noqa: F401
from pyspark.sql import SparkSession
from pyspark.sql.streaming import StreamingQuery
from yt.wrapper import YtClient

EXCLUDED_COLUMNS = ["transaction_id", "http_headers"]


class SPYTStreamingBenchmark:
    def __init__(self):
        self.streaming_dir = None
        self.consumer = None
        self.result_table = None
        self.checkpoints_root = None
        self.proxy = None
        self.client = None
        self.spark = None
        self.queue_path = None
        self.batch_stats = {}  # batch_id -> dict

    def main(self):
        try:
            self.parse_arguments()
            self.initialize_client()

            if self.args.create_streaming_objects:
                self.create_streaming_objects_if_not_exists()

            self.create_spark_session()
            self.streaming()
        except Exception as ex:
            logging.error(f"Exception in main: {ex}")
        finally:
            self.cleanup()

    def parse_arguments(self):
        parser = argparse.ArgumentParser()
        parser.add_argument("--streaming-dir", type=str, required=True)
        parser.add_argument("--create-streaming-objects", action='store_true',
                            help="Recreate streaming objects")
        parser.add_argument("--full-proxy-name", type=str, required=True)
        parser.add_argument("--queue-path", type=str, required=True)
        parser.add_argument("--tx-mode-enabled", action='store_true')
        self.args = parser.parse_args()

        self.streaming_dir = self.args.streaming_dir
        self.consumer = self.streaming_dir + "/consumer"
        self.result_table = self.streaming_dir + "/result"
        self.checkpoints_root = self.streaming_dir + "/checkpoints"
        self.queue_path = self.args.queue_path

    def initialize_client(self):
        self.proxy = self.args.full_proxy_name.split(".")[0]
        token = os.environ.get('YT_SECURE_VAULT_YT_TOKEN') or os.environ.get('YT_TOKEN')
        if not token:
            raise ValueError("YT_TOKEN or YT_SECURE_VAULT_YT_TOKEN environment variable must be set")
        self.client = YtClient(proxy=self.args.full_proxy_name, token=token)

    def create_spark_session(self):
        builder = (SparkSession.builder.appName('SPYT Streaming Benchmark')
                   .config("spark.streaming.stopGracefullyOnShutdown", True)
                   .config("spark.sql.adaptive.enabled", False)
                   .config("spark.yt.write.dynBatchSize", 10000)
                   .config("spark.ytsaurus.rpc.job.proxy.enabled", False))
        builder = builder.config("spark.yt.streaming.transactional", self.args.tx_mode_enabled)
        self.spark = builder.getOrCreate()
        logging.info("Created spark session")

    def cleanup(self):
        if self.spark is not None:
            self.spark.stop()
        logging.info("Cleanup completed")

    def create_streaming_objects_if_not_exists(self):
        self.create_consumer_if_not_exists()
        self.create_result_table_if_not_exists()
        logging.info("Finish creating streaming objects")

    def create_consumer_if_not_exists(self):
        if self.client.exists(self.consumer):
            logging.info("consumer already exists")
            return

        self.client.create("queue_consumer", self.consumer, recursive=True)
        self.client.unmount_table(self.consumer, sync=True)
        self.retry(lambda: (
            self.client.set(f"{self.consumer}/@tablet_cell_bundle", "default")
        ))
        self.client.mount_table(self.consumer, sync=True)
        logging.info("Finish create and mount consumer")

    def create_result_table_if_not_exists(self):
        if self.client.exists(self.result_table):
            logging.info("result table already exists")
            return

        # Get schema from the source queue, dropping columns we cannot serialize cleanly
        queue_schema = [f for f in self.client.get(self.queue_path + "/@schema")
                        if f["name"] not in EXCLUDED_COLUMNS]

        if self.args.tx_mode_enabled:
            # For transactional mode, create dynamic ordered table
            self.client.create("table", self.result_table, recursive=True,
                             attributes={"dynamic": True, "schema": queue_schema})
            self.client.unmount_table(self.result_table, sync=True)
            self.retry(lambda: (
                self.client.set(f"{self.result_table}/@tablet_cell_bundle", "default")
            ))
            # For ordered table, we don't need to specify sort order as it's dynamic
            self.client.mount_table(self.result_table, sync=True)
            logging.info("Finish create and mount result table (ordered/dynamic for transactional mode)")
        else:
            # For non-transactional mode, create sorted table
            # Add sort columns to schema for sorted table
            sort_columns = ["__spyt_streaming_src_tablet_index", "__spyt_streaming_src_row_index"]
            sorted_schema = []

            # Add service columns as keys (sort columns)
            for col_name in sort_columns:
                sorted_schema.append({
                    "name": col_name,
                    "type": "int64",
                    "sort_order": "ascending"
                })

            # Add all other columns as values
            for field in queue_schema:
                if field["name"] not in sort_columns:
                    # Remove sort_order if present for non-key columns
                    field_copy = field.copy()
                    field_copy.pop("sort_order", None)
                    sorted_schema.append(field_copy)

            self.client.create("table", self.result_table, recursive=True,
                             attributes={"dynamic": True, "schema": sorted_schema})
            self.client.unmount_table(self.result_table, sync=True)
            self.retry(lambda: (
                self.client.set(f"{self.result_table}/@tablet_cell_bundle", "default")
            ))
            self.client.mount_table(self.result_table, sync=True)
            logging.info("Finish create and mount result table (sorted for non-transactional mode)")

    def streaming(self):
        logging.info("Starting streaming job...")

        # Register consumer with the queue
        cluster_consumer = f"<cluster={self.proxy}>" + self.consumer
        try:
            self.client.register_queue_consumer(self.queue_path, cluster_consumer, vital=True)
            logging.info(f"Registered consumer {cluster_consumer} with queue {self.queue_path}")
        except Exception as e:
            logging.warning(f"Failed to register consumer (might already be registered): {e}")

        query = None
        start_ts = time.time()
        try:
            logging.info("Streaming start time: %s", time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(start_ts)))
            query = self.start_streaming_query()
            logging.info("Streaming query started")

            target_offset_sum = 1000000
            while True:
                self.log_new_batches(query)

                try:
                    rows = list(self.client.select_rows(f"[offset] from [{self.consumer}]"))
                    current_offset_sum = sum(row["offset"] for row in rows)
                    logging.info(f"Current offset sum: {current_offset_sum} / {target_offset_sum}")

                    if current_offset_sum >= target_offset_sum:
                        logging.info("Target offset sum reached, stopping streaming")
                        break
                except Exception as e:
                    logging.warning(f"Failed to check offset sum: {e}")

                if not query.isActive:
                    logging.warning("Streaming query is not active, restarting")
                    query.stop()
                    query = self.start_streaming_query()

                time.sleep(30)
        except Exception as ex:
            logging.error(f"Exception in streaming: {ex}")
        finally:
            if query is not None:
                self.log_new_batches(query)
                query.stop()
            end_ts = time.time()
            logging.info("Streaming end time: %s", time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(end_ts)))
            logging.info("Total streaming wall time: %.2f seconds", end_ts - start_ts)
            self.print_summary_table(end_ts - start_ts)

    def log_new_batches(self, query: StreamingQuery):
        for progress in query.recentProgress:
            batch_id = progress["batchId"]
            if batch_id in self.batch_stats:
                continue
            duration_ms = progress.get("durationMs") or {}
            stats = {
                "triggerExecutionMs": duration_ms.get("triggerExecution"),
                "addBatchMs": duration_ms.get("addBatch"),
                "numInputRows": progress.get("numInputRows"),
                "inputRowsPerSecond": progress.get("inputRowsPerSecond"),
                "processedRowsPerSecond": progress.get("processedRowsPerSecond"),
                "timestamp": progress.get("timestamp"),
            }
            self.batch_stats[batch_id] = stats
            logging.info(
                "Batch %s: triggerExecutionMs=%s addBatchMs=%s numInputRows=%s "
                "inputRowsPerSecond=%s processedRowsPerSecond=%s timestamp=%s",
                batch_id,
                stats["triggerExecutionMs"],
                stats["addBatchMs"],
                stats["numInputRows"],
                stats["inputRowsPerSecond"],
                stats["processedRowsPerSecond"],
                stats["timestamp"],
            )

    def print_summary_table(self, total_seconds: float):
        headers = ["batch_id", "triggerExecutionMs", "addBatchMs", "numInputRows",
                   "inputRows/s", "processedRows/s", "timestamp"]

        def fmt_num(v):
            if isinstance(v, (int, float)):
                return f"{v:.2f}" if isinstance(v, float) else str(v)
            return str(v)

        rows = []
        for batch_id in sorted(self.batch_stats):
            s = self.batch_stats[batch_id]
            rows.append([
                str(batch_id),
                str(s["triggerExecutionMs"]),
                str(s["addBatchMs"]),
                str(s["numInputRows"]),
                fmt_num(s["inputRowsPerSecond"]),
                fmt_num(s["processedRowsPerSecond"]),
                str(s["timestamp"]),
            ])
        widths = [max(len(h), *(len(r[i]) for r in rows)) if rows else len(h) for i, h in enumerate(headers)]
        sep = "+" + "+".join("-" * (w + 2) for w in widths) + "+"

        def fmt_row(row):
            return "| " + " | ".join(cell.ljust(widths[i]) for i, cell in enumerate(row)) + " |"

        print()
        print("Streaming benchmark summary")
        print(sep)
        print(fmt_row(headers))
        print(sep)
        for r in rows:
            print(fmt_row(r))
        print(sep)
        total_input_rows = sum((s["numInputRows"] or 0) for s in self.batch_stats.values())
        total_trigger_ms = sum((s["triggerExecutionMs"] or 0) for s in self.batch_stats.values())
        total_add_batch_ms = sum((s["addBatchMs"] or 0) for s in self.batch_stats.values())
        print(f"Batches: {len(self.batch_stats)}")
        print(f"Total input rows: {total_input_rows}")
        print(f"Total triggerExecution: {total_trigger_ms} ms")
        print(f"Total addBatch: {total_add_batch_ms} ms")
        print(f"Total wall time: {total_seconds:.2f} seconds")

    def start_streaming_query(self) -> StreamingQuery:
        # Read stream from YT queue
        df = (self.spark.readStream
              .format("yt")
              .option("consumer_path", self.consumer)
              .option("parsing_type_v3", True)
              .option("include_service_columns", not self.args.tx_mode_enabled)
              .option("max_rows_per_partition", 50000)
              .load(self.queue_path)
              .drop(*EXCLUDED_COLUMNS))

        write_options = {
            "checkpointLocation": f"yt:/{self.checkpoints_root}/benchmark",
            "path": self.result_table,
            "write_type_v3": True
        }

        # Write stream to result table
        query = (df
                 .writeStream
                 .outputMode("append")
                 .format("yt")
                 .options(**write_options)
                 .start())

        return query

    def retry(self, code_block, retries=5, delay=2):
        for attempt in range(retries):
            try:
                code_block()
                return
            except Exception as e:
                if attempt == retries - 1:  # Last attempt
                    raise e
                time.sleep(delay)
                logging.warning(f"Attempt {attempt + 1} failed: {e}")


if __name__ == '__main__':
    logging.basicConfig(level=logging.INFO, format='%(asctime)s - %(levelname)s - %(message)s')
    benchmark = SPYTStreamingBenchmark()
    benchmark.main()
