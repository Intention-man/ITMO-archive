import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class SetTest {

    private final int NUM_THREADS_SMALL = 4;
    private final int NUM_THREADS_LARGE = 8;
    private final int OPERATIONS_PER_THREAD = 1000;
    private final int SINGLE_OP_COUNT = 20;

    @Test
    public void testInitiallyEmpty() {
        Set<Integer> set = new SetImpl<>();
        assertTrue("New set should be empty", set.isEmpty());
        assertFalse("Contains on empty set should be false", set.contains(1));
    }

    @Test
    public void testAddSingleElement() {
        Set<Integer> set = new SetImpl<>();
        assertTrue("Add new element should return true", set.add(10));
        assertFalse("Set should not be empty after add", set.isEmpty());
        assertTrue("Set should contain added element", set.contains(10));
    }

    @Test
    public void testAddDuplicate() {
        Set<Integer> set = new SetImpl<>();
        set.add(10);
        assertFalse("Add duplicate element should return false", set.add(10));
        assertTrue("Set should still contain element after duplicate add attempt", set.contains(10));
    }

    @Test
    public void testRemoveExistingElement() {
        Set<Integer> set = new SetImpl<>();
        set.add(10);
        assertTrue("Remove existing element should return true", set.remove(10));
        assertFalse("Set should not contain removed element", set.contains(10));
        assertTrue("Set should be empty after removing only element", set.isEmpty());
    }

    @Test
    public void testRemoveNonExistingElement() {
        Set<Integer> set = new SetImpl<>();
        set.add(10);
        assertFalse("Remove non-existing element should return false", set.remove(20));
        assertTrue("Set should still contain original element", set.contains(10));
    }

    @Test
    public void testAddAndRemoveMultipleElements() {
        Set<Integer> set = new SetImpl<>();
        for (int i = 0; i < SINGLE_OP_COUNT; i++) {
            assertTrue(set.add(i));
        }
        for (int i = 0; i < SINGLE_OP_COUNT; i++) {
            assertTrue(set.contains(i));
        }
        assertFalse(set.isEmpty());

        for (int i = 0; i < SINGLE_OP_COUNT; i += 2) {
            assertTrue(set.remove(i));
        }
        for (int i = 0; i < SINGLE_OP_COUNT; i++) {
            if (i % 2 == 0) {
                assertFalse(set.contains(i));
            } else {
                assertTrue(set.contains(i));
            }
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void testAddNull() {
        Set<Integer> set = new SetImpl<>();
        set.add(null);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testRemoveNull() {
        Set<Integer> set = new SetImpl<>();
        set.remove(null);
    }

    @Test
    public void testContainsNull() {
        Set<Integer> set = new SetImpl<>();
        set.add(1);
        assertFalse(set.contains(null));
    }

    @Test
    public void concurrentAddDistinctElements() throws InterruptedException {
        final Set<Integer> set = new SetImpl<>();
        List<Thread> threads = new ArrayList<>();
        final CyclicBarrier barrier = new CyclicBarrier(NUM_THREADS_SMALL + 1);

        for (int i = 0; i < NUM_THREADS_SMALL; i++) {
            final int threadId = i;
            threads.add(new Thread(() -> {
                try {
                    barrier.await();
                    for (int j = 0; j < OPERATIONS_PER_THREAD; j++) {
                        assertTrue(set.add(threadId * OPERATIONS_PER_THREAD + j));
                    }
                } catch (InterruptedException | BrokenBarrierException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        for (Thread t : threads) t.start();
        try { barrier.await(); } catch (Exception e) { fail("Barrier error"); }
        for (Thread t : threads) t.join();

        for (int i = 0; i < NUM_THREADS_SMALL * OPERATIONS_PER_THREAD; i++) {
            assertTrue("Element " + i + " should be in the set", set.contains(i));
        }
        assertFalse(set.isEmpty());
    }

    @Test
    public void concurrentAddAndRemoveSameElement() throws InterruptedException {
        final Set<Integer> set = new SetImpl<>();
        final int element = 42;
        final int numAttempts = NUM_THREADS_LARGE * 10;
        final CyclicBarrier barrier = new CyclicBarrier(NUM_THREADS_LARGE + 1);
        final AtomicInteger addSuccesses = new AtomicInteger(0);
        final AtomicInteger removeSuccesses = new AtomicInteger(0);
        List<Thread> threads = new ArrayList<>();

        for (int i = 0; i < NUM_THREADS_LARGE; i++) {
            threads.add(new Thread(() -> {
                try {
                    barrier.await();
                    for (int k = 0; k < numAttempts / NUM_THREADS_LARGE; k++) {
                        if (set.add(element)) {
                            addSuccesses.incrementAndGet();
                        }
                        if (set.remove(element)) {
                            removeSuccesses.incrementAndGet();
                        }
                    }
                } catch (InterruptedException | BrokenBarrierException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        for (Thread t : threads) t.start();
        try { barrier.await(); } catch (Exception e) { fail("Barrier error"); }
        for (Thread t : threads) t.join();

        int finalAddSuccesses = addSuccesses.get();
        int finalRemoveSuccesses = removeSuccesses.get();

        assertTrue("Adds must be >= removes", finalAddSuccesses >= finalRemoveSuccesses);
        assertTrue("Difference between adds and removes <= 1", (finalAddSuccesses - finalRemoveSuccesses) <= 1);

        if (finalAddSuccesses > finalRemoveSuccesses) {
            assertTrue("If adds > removes, element should be present", set.contains(element));
            assertFalse(set.isEmpty());
        } else {
            assertFalse("If adds == removes, element should NOT be present", set.contains(element));
        }
    }

    @Test
    public void concurrentRemoveOfSameElement() throws InterruptedException {
        final Set<Integer> set = new SetImpl<>();
        final int element = 42;

        assertTrue("Element should be added", set.add(element));

        final int numThreads = NUM_THREADS_SMALL;
        final CyclicBarrier barrier = new CyclicBarrier(numThreads + 1);
        final AtomicInteger successfulRemoves = new AtomicInteger(0);
        final List<Thread> threads = new ArrayList<>();

        for (int i = 0; i < numThreads; i++) {
            threads.add(new Thread(() -> {
                try {
                    barrier.await();
                    if (set.remove(element)) {
                        successfulRemoves.incrementAndGet();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    fail("Exception in thread: " + e.getMessage());
                }
            }));
        }

        for (Thread t : threads) t.start();
        try { barrier.await(); } catch (Exception e) { fail("Barrier error"); }
        for (Thread t : threads) t.join();

        assertEquals("Only one thread should have successfully removed the element", 1, successfulRemoves.get());
        assertFalse("Element should not be in set after removal", set.contains(element));
        assertTrue(set.isEmpty());
    }

    @Test
    public void concurrentStressAllOperations() throws InterruptedException {
        final Set<Integer> set = new SetImpl<>();
        final List<Thread> threads = new ArrayList<>();
        final int numElements = OPERATIONS_PER_THREAD;
        final CyclicBarrier barrier = new CyclicBarrier(NUM_THREADS_LARGE + 1);

        for (int i = 0; i < NUM_THREADS_LARGE; i++) {
            final int threadBaseValue = i * (numElements / 2);
            threads.add(new Thread(() -> {
                try {
                    barrier.await();
                    for (int j = 0; j < numElements; j++) {
                        int val = threadBaseValue + j;
                        set.add(val);
                        set.contains(val);
                        if (j % 3 == 0) {
                            set.remove(val);
                            assertNotEquals(set.contains(val), set.add(val));
                        }
                        if (j % 10 == 0) {
                            set.isEmpty();
                        }
                    }
                } catch (InterruptedException | BrokenBarrierException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        for (Thread t : threads) t.start();
        try { barrier.await(); } catch (Exception e) { fail("Barrier error"); }
        for (Thread t : threads) t.join();
        System.out.println("Concurrent stress test finished. isEmpty() reports: " + set.isEmpty());
    }
}
