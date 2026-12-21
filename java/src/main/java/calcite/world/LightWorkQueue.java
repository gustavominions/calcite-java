package calcite.world;

/** FIFO of full packed positions and light propagation metadata, without a node per entry. */
final class LightWorkQueue {
    private long[] positions = new long[16];
    private int[] work = new int[16];
    private int read, size;

    boolean isEmpty() { return size == 0; }

    void add(long position, int level, int directions, boolean flag) {
        if (size == positions.length) grow();
        int index = (read + size) & (positions.length - 1);
        positions[index] = position;
        work[index] = level | (directions << 4) | (flag ? 1 << 10 : 0);
        size++;
    }

    long firstPosition() { return positions[read]; }

    int removeFirstWork() {
        int bits = work[read];
        read = (read + 1) & (positions.length - 1);
        size--;
        return bits;
    }

    private void grow() {
        int capacity = Math.multiplyExact(positions.length, 2);
        long[] newPositions = new long[capacity];
        int[] newWork = new int[capacity];
        int tail = size - read;
        System.arraycopy(positions, read, newPositions, 0, tail);
        System.arraycopy(work, read, newWork, 0, tail);
        System.arraycopy(positions, 0, newPositions, tail, read);
        System.arraycopy(work, 0, newWork, tail, read);
        positions = newPositions;
        work = newWork;
        read = 0;
    }
}
