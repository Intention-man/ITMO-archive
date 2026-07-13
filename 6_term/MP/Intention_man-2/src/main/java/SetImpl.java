import java.util.concurrent.atomic.AtomicMarkableReference;

public class SetImpl<T extends Comparable<T>> implements Set<T> {

    private final Node<T> head;
    private final Node<T> tail;

    private static class Node<T extends Comparable<T>> {
        final T value;
        final AtomicMarkableReference<Node<T>> next;

        Node(T value) {
            this.value = value;
            this.next = new AtomicMarkableReference<>(null, false);
        }

        Node(T value, Node<T> nextNode) {
            this.value = value;
            this.next = new AtomicMarkableReference<>(nextNode, false);
        }
    }

    private static class Window<T extends Comparable<T>> {
        final Node<T> pred;
        final Node<T> curr;

        Window(Node<T> pred, Node<T> curr) {
            this.pred = pred;
            this.curr = curr;
        }
    }

    public SetImpl() {
        this.tail = new Node<>(null, null);
        this.head = new Node<>(null, this.tail);
    }

    private int compareNodeWithValue(Node<T> node, T value) {
        if (node == head) return -1;
        if (node == tail) return 1;
        return node.value.compareTo(value);
    }

    private Window<T> findWindow(T value) {
        Node<T> pred, curr, succ;
        boolean[] marked = {false};

        retry_find:
        while (true) {
            pred = head;
            curr = pred.next.getReference();

            while (true) {
                succ = curr.next.get(marked);

                while (marked[0]) {
                    if (!pred.next.compareAndSet(curr, succ, false, false)) {
                        continue retry_find;
                    }
                    curr = succ;
                    succ = curr.next.get(marked);
                }

                if (curr == tail || compareNodeWithValue(curr, value) >= 0) {
                    return new Window<>(pred, curr);
                }
                pred = curr;
                curr = succ;
            }
        }
    }

    @Override
    public boolean add(T value) {
        if (value == null) throw new IllegalArgumentException("Null values are not permitted.");
        Node<T> newNode = new Node<>(value);
        while (true) {
            Window<T> window = findWindow(value);
            Node<T> pred = window.pred;
            Node<T> curr = window.curr;

            if (curr != tail && compareNodeWithValue(curr, value) == 0) {
                return false;
            }

            newNode.next.set(curr, false);
            if (pred.next.compareAndSet(curr, newNode, false, false)) {
                return true;
            }
        }
    }

    @Override
    public boolean remove(T value) {
        if (value == null) throw new IllegalArgumentException("Null values are not permitted.");
        while (true) {
            Window<T> window = findWindow(value);
            Node<T> pred = window.pred;
            Node<T> curr = window.curr;

            if (curr == tail || compareNodeWithValue(curr, value) != 0) {
                return false;
            }

            Node<T> succ = curr.next.getReference();
            if (curr.next.compareAndSet(succ, succ, false, true)) {
                pred.next.compareAndSet(curr, succ, false, false);
                return true;
            }
        }
    }


    @Override
    public boolean contains(T value) {
        if (value == null) return false;
        Node<T> current = head.next.getReference();
        while (current != tail) {
            if (compareNodeWithValue(current, value) >= 0) {
                break;
            }
            current = current.next.getReference();
        }
        return current != tail &&
                compareNodeWithValue(current, value) == 0 &&
                !current.next.isMarked();
    }

    @Override
    public boolean isEmpty() {
        while (true) {
            Node<T> firstNodeAfterHead = head.next.getReference();
            if (firstNodeAfterHead == tail) {
                return true;
            }
            boolean[] firstNodeIsMarked = {false};
            Node<T> nodeAfterFirst = firstNodeAfterHead.next.get(firstNodeIsMarked);

            if (!firstNodeIsMarked[0]) {
                return false;
            }
            if (head.next.compareAndSet(firstNodeAfterHead, nodeAfterFirst, false, false)) {
                continue;
            } else {
                continue;
            }
        }
    }
}
