package calcite.wire;

import calcite.wire.ScalarItemStacks.BookText;
import calcite.wire.ScalarItemStacks.WritableBook;
import calcite.wire.ScalarItemStacks.WrittenBook;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Plain detached book values, not a Play editing or signing route. */
public final class StockBookCodec {
    public static final int PAGES = 100, TITLE = 32, WRITABLE_PAGE = 1024, TEXT = 32767;
    private static final NbtCodec.Limits PLAIN_PAGE = new NbtCodec.Limits(1, 1, 65538, 1);

    private StockBookCodec() {}

    static WritableBook readWritable(PacketReader r) throws ProtocolException {
        return new WritableBook(readPages(r, false));
    }

    static WrittenBook readWritten(PacketReader r) throws ProtocolException {
        var title = readString(r, TITLE);
        String author = r.string(TEXT);
        int generation = r.varInt();
        return new WrittenBook(title, author, generation, readPages(r, true), r.bool());
    }

    private static List<BookText> readPages(PacketReader r, boolean written) throws ProtocolException {
        int count = r.count(PAGES);
        var pages = new ArrayList<BookText>(count);
        for (int i = 0; i < count; i++) {
            pages.add(written ? new BookText(readPage(r), r.bool() ? readPage(r) : null) : readString(r, WRITABLE_PAGE));
        }
        return pages;
    }

    private static BookText readString(PacketReader r, int max) throws ProtocolException {
        return new BookText(r.string(max), r.bool() ? r.string(max) : null);
    }

    private static String readPage(PacketReader r) throws ProtocolException {
        try {
            if (NbtCodec.readNetwork(r, PLAIN_PAGE) instanceof NbtCodec.StringTag tag) return tag.value();
        } catch (IOException outsidePlainText) {
            throw new ProtocolException("written page outside the stock plain text subset");
        }
        throw new ProtocolException("written page outside the stock plain text subset");
    }

    static void writeWritable(PacketWriter w, WritableBook book) throws ProtocolException {
        w.varInt(book.pages().size());
        for (var page : book.pages()) writeString(w, page, WRITABLE_PAGE);
    }

    static void writeWritten(PacketWriter w, WrittenBook book) throws ProtocolException {
        writeString(w, book.title(), TITLE);
        w.string(book.author(), TEXT).varInt(book.generation()).varInt(book.pages().size());
        for (var page : book.pages()) {
            writePage(w, page.raw());
            w.bool(page.filtered() != null);
            if (page.filtered() != null) writePage(w, page.filtered());
        }
        w.bool(book.resolved());
    }

    private static void writeString(PacketWriter w, BookText value, int max) throws ProtocolException {
        w.string(value.raw(), max).bool(value.filtered() != null);
        if (value.filtered() != null) w.string(value.filtered(), max);
    }

    private static void writePage(PacketWriter w, String text) throws ProtocolException {
        try {
            w.raw(NbtCodec.writeNetwork(new NbtCodec.StringTag(text)));
        } catch (IOException outsidePlainText) {
            throw new ProtocolException("written page outside the stock plain text subset");
        }
    }

    static boolean valid(WritableBook book) {
        return book.pages().size() <= PAGES && book.pages().stream().allMatch(p -> valid(p, WRITABLE_PAGE, false));
    }

    static boolean valid(WrittenBook book) {
        return valid(book.title(), TITLE, false) && validString(book.author(), TEXT, false)
                && book.generation() >= 0 && book.generation() <= 3 && book.pages().size() <= PAGES
                && book.pages().stream().allMatch(p -> valid(p, TEXT, true));
    }

    private static boolean valid(BookText t, int max, boolean json) {
        return validString(t.raw(), max, json) && (t.filtered() == null || validString(t.filtered(), max, json));
    }

    private static boolean validString(String text, int max, boolean json) {
        if ((json ? jsonUnits(text) : text.length()) > max || !paired(text)) return false;
        int modifiedUtfBytes = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            modifiedUtfBytes += c > 0 && c < 128 ? 1 : c < 2048 ? 2 : 3;
            if (modifiedUtfBytes > 65535) return false;
        }
        return true;
    }

    public static boolean paired(String text) {
        return text.codePoints().noneMatch(p -> p >= 0xd800 && p <= 0xdfff);
    }

    public static long jsonUnits(String text) {
        long units = 2;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            units += switch (c) {
                case '"', '\\', '\b', '\f', '\n', '\r', '\t' -> 2;
                default -> c < 32 ? 6 : 1;
            };
        }
        return units;
    }
}
