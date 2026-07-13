#define DOCTEST_CONFIG_IMPLEMENT_WITH_MAIN
#include "doctest.h"
#include <chrono>
#include <future>
#include <iostream>
#include <pthread.h>
#include <unistd.h>

#include <cstdlib>
#include <sys/types.h>
#include <sys/wait.h>
#include <thread>

void *lock_single(void *arg) {
  pthread_mutex_t *mutex = static_cast<pthread_mutex_t *>(arg);
  pthread_mutex_lock(mutex);
  sleep(1);
  pthread_mutex_unlock(mutex);
  return nullptr;
}

void *lock_pair(void *arg) {
  auto *pair =
      static_cast<std::pair<pthread_mutex_t *, pthread_mutex_t *> *>(arg);
  pthread_mutex_lock(pair->first);
  sleep(1);
  pthread_mutex_lock(pair->second);
  pthread_mutex_unlock(pair->second);
  pthread_mutex_unlock(pair->first);
  return nullptr;
}

bool run_with_timeout(std::function<void()> func, int seconds) {
  auto future = std::async(std::launch::async, func);
  if (future.wait_for(std::chrono::seconds(seconds)) ==
      std::future_status::timeout) {
    std::cerr << "Test timed out!" << std::endl;
    return false;
  }
  return true;
}

TEST_CASE("Single Mutex No Deadlock") {
  pthread_mutex_t mutex = PTHREAD_MUTEX_INITIALIZER;
  pthread_t t1, t2;

  pthread_create(&t1, nullptr, lock_single, &mutex);
  pthread_create(&t2, nullptr, lock_single, &mutex);

  pthread_join(t1, nullptr);
  pthread_join(t2, nullptr);

  CHECK(true);
}

TEST_CASE("Two Mutexes No Deadlock") {
  pthread_mutex_t mutex1 = PTHREAD_MUTEX_INITIALIZER;
  pthread_mutex_t mutex2 = PTHREAD_MUTEX_INITIALIZER;
  pthread_t t1, t2;

  std::pair<pthread_mutex_t *, pthread_mutex_t *> mutex_pair(&mutex1, &mutex2);

  pthread_create(&t1, nullptr, lock_pair, &mutex_pair);
  pthread_create(&t2, nullptr, lock_pair, &mutex_pair);

  pthread_join(t1, nullptr);
  pthread_join(t2, nullptr);

  CHECK(true);
}

pthread_mutex_t mutex1, mutex2;

void *cause_deadlock(void *arg) {
  auto *mutexes =
      static_cast<std::pair<pthread_mutex_t *, pthread_mutex_t *> *>(arg);
  pthread_mutex_lock(mutexes->first);
  sleep(1);
  pthread_mutex_lock(mutexes->second);
  pthread_mutex_unlock(mutexes->second);
  pthread_mutex_unlock(mutexes->first);
  return nullptr;
}

void run_deadlock_test() {
  pthread_t t1, t2;

  std::pair<pthread_mutex_t *, pthread_mutex_t *> pair1 = {&mutex1, &mutex2};
  std::pair<pthread_mutex_t *, pthread_mutex_t *> pair2 = {&mutex2, &mutex1};

  pthread_create(&t1, nullptr, cause_deadlock, &pair1);
  pthread_create(&t2, nullptr, cause_deadlock, &pair2);

  pthread_join(t1, nullptr);
  pthread_join(t2, nullptr);
}

TEST_CASE("Simple Deadlock Test") {
  pid_t pid = fork();
  if (pid == -1) {
    FAIL("Fork failed");
  } else if (pid == 0) {
    // Дочерний процесс
    run_deadlock_test();
    exit(EXIT_SUCCESS); // В отсутствие дедлока
  } else {
    // Родительский процесс
    int status;
    waitpid(pid, &status, 0);

    if (WIFEXITED(status)) {
      int exit_status = WEXITSTATUS(status);
      CHECK(exit_status == EXIT_FAILURE);
    } else {
      FAIL("Child process did not exit cleanly");
    }
  }
}