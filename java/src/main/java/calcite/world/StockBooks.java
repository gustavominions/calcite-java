package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.ScalarItemStacks.BookText;
import calcite.wire.ScalarItemStacks.Value;
import calcite.wire.ScalarItemStacks.WritableBook;
import calcite.wire.ScalarItemStacks.WrittenBook;
import calcite.wire.StockBookCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Detached document side of plain filterable book text. */
final class StockBooks {
    private StockBooks() {}

    record Parsed(Value book, String error) {
        static Parsed bad(String error) { return new Parsed(null, error); }
    }
    private record Text(BookText value, String error) {}
    private record Pages(List<BookText> values, String error) {}

    static Parsed read(Object value, boolean nbt, boolean written) {
        var fields = record(value);
        if (fields == null) return null;
        for (Object key : fields.keySet()) {
            if (!"pages".equals(key) && (!written || !List.of("title","author","generation","resolved").contains(key))) return null;
        }
        var pages = fields.containsKey("pages") ? pages(fields.get("pages"), nbt, written) : new Pages(List.of(),null);
        if (pages == null) return null;
        if (!written) return pages.error() == null ? new Parsed(new WritableBook(pages.values()),null) : Parsed.bad(pages.error());

        if (!fields.containsKey("title")) return Parsed.bad("No key title in MapLike[" + StockItemData.display(value,nbt) + "]");
        if (!fields.containsKey("author")) return Parsed.bad("No key author in MapLike[" + StockItemData.display(value,nbt) + "]");
        var title = filterable(fields.get("title"), nbt, StockBookCodec.TITLE, false);
        String author = string(fields.get("author"));
        Integer generation = fields.containsKey("generation") ? StockItemData.intValue(fields.get("generation"),nbt) : Integer.valueOf(0);
        boolean resolved = false;
        if (fields.containsKey("resolved")) {
            Object flag = fields.get("resolved");
            var number = StockItemData.nbtNumber(flag);
            if (nbt && number != null) resolved = number != 0;
            else if (!nbt && flag instanceof Boolean b) resolved = b;
            else return null;
        }
        if (title == null || author == null || generation == null || author.length() > StockBookCodec.TEXT || !StockBookCodec.paired(author))
            return null;
        String genError = generation >= 0 && generation <= 3 ? null : "Value must be within range [0;3]: " + generation;
        String error = null;
        for (String candidate : new String[]{title.error(),genError,pages.error()}) {
            if (candidate == null) continue;
            if (error != null) return null;
            error = candidate;
        }
        if (error != null) return Parsed.bad(error);
        return new Parsed(new WrittenBook(title.value(),author,generation,pages.values(),resolved),null);
    }

    static Parsed readStyled(Object value, boolean nbt) {
        var fields = record(value);
        if (fields == null || !fields.containsKey("title") || !fields.containsKey("author")
                || !fields.keySet().stream().allMatch(List.of("title","author","generation","resolved","pages")::contains)) return null;
        var title = filterable(fields.get("title"), nbt, StockBookCodec.TITLE, false);
        var author = string(fields.get("author"));
        Object gen = fields.get("generation");
        var generation = gen == null ? Integer.valueOf(0) : StockItemData.intValue(gen, nbt);
        if (title == null || title.error() != null || author == null || generation == null || generation < 0 || generation > 3
                || !StockBookCodec.paired(author) || author.length() > StockBookCodec.TEXT) return null;
        Boolean resolved = StockItemData.booleanField(fields, "resolved", nbt, false);
        if (resolved == null) return null;
        List<?> rawPages = fields.containsKey("pages") ? StockItemText.elements(fields.get("pages"), nbt) : List.of();
        if (rawPages == null || rawPages.size() > StockBookCodec.PAGES) return null;
        var pages = new ArrayList<StockBookCodec.Page>(rawPages.size());
        for (Object raw : rawPages) {
            var filter = record(raw);
            if (filter != null && filter.containsKey("raw")) {
                if (filter.size() > (filter.containsKey("filtered") ? 2 : 1)) return null;
                Tag visible = passive(filter.get("raw"), nbt);
                Tag filtered = filter.containsKey("filtered") ? passive(filter.get("filtered"), nbt) : null;
                if (visible == null || filter.containsKey("filtered") && filtered == null) return null;
                pages.add(new StockBookCodec.Page(visible, filtered));
            } else {
                Tag page = passive(raw, nbt);
                if (page == null) return null;
                pages.add(new StockBookCodec.Page(page, null));
            }
        }
        try { return new Parsed(new StockBookCodec.StyledBook(title.value(), author, generation, pages, resolved), null); }
        catch (IllegalArgumentException outside) { return null; }
    }

    private static Tag passive(Object raw, boolean nbt) {
        var plain = contents(raw, true);
        if (plain != null && bounds(plain, StockBookCodec.TEXT, true) == null) return new StringTag(plain);
        var label = StockItemData.passiveLabel(raw, nbt);
        return label == null ? null : label.saved();
    }

    private static Pages pages(Object raw, boolean nbt, boolean written) {
        var entries = StockItemText.elements(raw,nbt);
        if (entries == null) return null;
        if (entries.size() > StockBookCodec.PAGES) return written ? null
                : new Pages(null,"List is too long: " + entries.size() + ", expected range [0-100]");
        var good = new ArrayList<BookText>();
        String errors = null;
        for (Object entry : entries) {
            var page = filterable(entry,nbt,written ? StockBookCodec.TEXT : StockBookCodec.WRITABLE_PAGE,written);
            if (page == null) return null;
            if (page.error() != null) errors = StockItemText.prepend(errors,page.error());
            else good.add(page.value());
        }
        return new Pages(good,errors);
    }

    private static Text filterable(Object raw, boolean nbt, int max, boolean writtenPage) {
        var map = record(raw);
        if (map != null && map.containsKey("raw")) {
            if (map.size() > (map.containsKey("filtered") ? 2 : 1)) return null;
            var plain = contents(map.get("raw"),writtenPage);
            var filtered = map.containsKey("filtered") ? contents(map.get("filtered"),writtenPage) : null;
            if (plain == null || filtered == null && map.containsKey("filtered")) return null;
            String rawError = bounds(plain,max,writtenPage);
            String filterError = filtered == null ? null : bounds(filtered,max,writtenPage);
            if (rawError != null || filterError != null) return null;
            return new Text(new BookText(plain,filtered),null);
        }
        var plain = contents(raw,writtenPage);
        if (plain == null) return null;
        String error = bounds(plain,max,writtenPage);
        if (error == null) return new Text(new BookText(plain,null),null);
        if (map != null) return null;
        return new Text(null,"Failed to parse either. First: " + (nbt ? "Not a map: " : "Not a JSON object: ")
                + StockItemData.display(raw,nbt) + "; Second: " + error);
    }

    private static String bounds(String s, int max, boolean writtenPage) {
        if (writtenPage) return StockBookCodec.jsonUnits(s) > max ? "Component was too large: greater than max size 32767" : null;
        return s.length() > max ? "String " + StockItemData.display(s,false) + " is too long: " + s.length()
                + ", expected range [0-" + max + "]" : null;
    }

    private static String contents(Object raw, boolean writtenPage) {
        String plain = string(raw);
        if (plain == null && writtenPage) {
            var fields = record(raw);
            if (fields != null && fields.size() == 1) plain = string(fields.get("text"));
        }
        return plain != null && StockBookCodec.paired(plain) ? plain : null;
    }

    private static String string(Object raw) {
        return raw instanceof String s ? s : raw instanceof StringTag s ? s.value() : null;
    }

    private static Map<?,?> record(Object raw) {
        return raw instanceof CompoundTag tag ? tag.children() : raw instanceof Map<?,?> map ? map : null;
    }
}
