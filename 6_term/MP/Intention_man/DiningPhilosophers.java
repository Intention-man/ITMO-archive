import java.util.concurrent.Semaphore;

class DiningPhilosophers {
    Semaphore[] forkLocks;

    public DiningPhilosophers() {
        forkLocks = new Semaphore[5];
        for (int i = 0; i < 5; i++){
            forkLocks[i] = new Semaphore(1);
        }
    }

    // call the run() method of any runnable to execute its code
    public void wantsToEat(int philosopher,
                           Runnable pickLeftFork,
                           Runnable pickRightFork,
                           Runnable eat,
                           Runnable putLeftFork,
                           Runnable putRightFork) throws InterruptedException {

        int leftIndex = philosopher;
        int rightIndex = (philosopher + 4) % 5;

        if (philosopher % 2 == 0) { // четные философы берут первой правую вилку
            forkLocks[rightIndex].acquire();
            pickRightFork.run();
            forkLocks[leftIndex].acquire();
            pickLeftFork.run();
        } else { // нечетные - левую
            forkLocks[leftIndex].acquire();
            pickLeftFork.run();
            forkLocks[rightIndex].acquire();
            pickRightFork.run();
        }

        eat.run();
          
        // освобождение вилок
        putLeftFork.run();
        forkLocks[leftIndex].release();
        putRightFork.run();
        forkLocks[rightIndex].release();
    }
}
