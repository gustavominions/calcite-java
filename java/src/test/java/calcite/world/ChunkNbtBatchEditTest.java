package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ChunkNbtBatchEditTest {
    public static void main(String[] args) throws Exception {
        var original = ChunkNbtDocument.createFull(new ChunkPos(-3, 7), -4)
                .withSection(section(2, "first")).withSection(section(-4, "second"));
        var replacement = section(-4, "replacement");
        var append = section(-2, "append");
        var expected = original.withSection(replacement).withSection(append);
        var edit = original.editSections();
        if (edit.finish() != original) throw new AssertionError("untouched edit rewrote the root");
        if (!edit.section(2).orElseThrow().tag().equals(original.section(2).orElseThrow().tag()))
            throw new AssertionError("original lookup changed");
        edit.replace(replacement);
        edit.replace(append);
        if (!Arrays.equals(expected.bytes(), edit.finish().bytes()))
            throw new AssertionError("section update changed serialized order");
        var fields = new LinkedHashMap<String, Tag>(original.tag().children());
        fields.put("sections", new ListTag(10, List.of(section(2, "a").tag(), section(2, "b").tag())));
        var duplicate = original.withTag(new CompoundTag(fields));
        var duplicateEdit = duplicate.editSections();
        if (!duplicateEdit.section(2).orElseThrow().tag().equals(section(2, "a").tag()))
            throw new AssertionError("duplicate lookup did not keep first");
        duplicateEdit.replace(section(-8, "unrelated"));
        if (!Arrays.equals(duplicate.withSection(section(-8, "unrelated")).bytes(), duplicateEdit.finish().bytes()))
            throw new AssertionError("unrelated duplicate was not preserved");
        try {
            duplicateEdit.replace(section(2, "ambiguous"));
            throw new AssertionError("replaced an ambiguous section");
        } catch (IllegalArgumentException expectedFailure) {
            if (!expectedFailure.getMessage().equals("duplicate chunk section at y=2")) throw expectedFailure;
        }
        System.out.println("ChunkNbtBatchEditTest: named-root bytes, append/replace order and duplicate semantics");
    }

    private static ChunkSectionNbt section(int y, String label) {
        return new ChunkSectionNbt(new CompoundTag(Map.of("Y", new ByteTag((byte)y),
                "example:label", new StringTag(label))));
    }
}
