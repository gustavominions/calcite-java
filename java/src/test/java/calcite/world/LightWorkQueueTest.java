package calcite.world;

/** Mixed dequeues/enqueues trigger wraparound as well as multiple growths. */
public final class LightWorkQueueTest {
    public static void main(String[] args) {
        var queue = new LightWorkQueue();
        int tail = 0, head = 0;
        for (int block = 0; block < 27; block++) {
            int incoming = (17 * block) % 31 + 13;
            for (int i = 0; i < incoming; i++, tail++)
                queue.add(position(tail), tail & 15, (tail * 13) & 63, flag(tail));
            int outgoing = Math.min(tail - head, (19 * block) % 29 + 2);
            for (int i = 0; i < outgoing; i++, head++) expect(queue, head);
        }
        while (!queue.isEmpty()) expect(queue, head++);
        if (head != tail) throw new AssertionError("wrong number of drained entries");
    }

    private static long position(int index) { return 0x93e4b6b32f31fbb7L * index; }
    private static boolean flag(int index) { return (index & 7) == 0; }

    private static void expect(LightWorkQueue queue, int index) {
        if (queue.isEmpty() || queue.firstPosition() != position(index))
            throw new AssertionError("position order changed at " + index);
        int meta = queue.removeFirstWork();
        if ((meta & 15) != (index & 15) || ((meta >>> 4) & 63) != ((index * 13) & 63)
                || ((meta & (1 << 10)) != 0) != flag(index))
            throw new AssertionError("wrong light metadata at " + index);
    }
}
