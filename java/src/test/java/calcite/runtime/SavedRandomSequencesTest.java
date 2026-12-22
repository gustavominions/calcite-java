package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.world.SavedRandomSequences;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

public final class SavedRandomSequencesTest {
    private static long[] state(SavedRandomSequences data,String id) {
        var rows=(CompoundTag)data.packed().children().get("sequences");
        var entry=(CompoundTag)rows.children().get(id);
        return ((LongArrayTag)entry.children().get("source")).value();
    }
    private static void equal(long[] actual,long a,long b) {
        assert actual.length==2&&actual[0]==a&&actual[1]==b:java.util.Arrays.toString(actual);
    }
    private static final class Access implements StockRandomCommand.Access {
        final SavedRandomSequences data;
        final List<byte[]> packets=new ArrayList<>();
        Access(SavedRandomSequences data){this.data=data;}
        public Optional<SavedRandomSequences> sequences(){return Optional.of(data);}
        public OptionalInt random(int bound){return OptionalInt.of(bound-1);}
        public void broadcast(List<byte[]> bodies){packets.addAll(bodies);}
    }
    private static String key(List<byte[]> packets)throws Exception {
        var c=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(c.children().get("extra") instanceof ListTag extra)c=(CompoundTag)extra.elements().getFirst();
        return ((StringTag)c.children().get("translate")).value();
    }
    public static void main(String[] args)throws Exception {
        try(var reader=new BufferedReader(new InputStreamReader(java.util.Objects.requireNonNull(
                SavedRandomSequencesTest.class.getResourceAsStream("/calcite/runtime/random-sequences-26.4.1.tsv")),
                StandardCharsets.US_ASCII))) {
            int rows=0;
            for(String line;(line=reader.readLine())!=null;) {
                var f=line.split("\\t");
                assert f.length==14:line;
                var data=SavedRandomSequences.load(Long.parseLong(f[0]),Optional.empty());
                String name=f[1];
                data.ensure(name);
                equal(state(data,name),Long.parseLong(f[2]),Long.parseLong(f[3]));
                for(int i=0;i<8;i++)assert data.draw(name,1000)==Integer.parseInt(f[4+i]):line;
                equal(state(data,name),Long.parseLong(f[12]),Long.parseLong(f[13]));
                var reloaded=SavedRandomSequences.load(Long.parseLong(f[0]),Optional.of(data.packed()));
                assert !reloaded.dirty();
                assert reloaded.draw(name,1000)==data.draw(name,1000);
                reloaded.checkpointed();reloaded.reset(name);
                assert !reloaded.dirty();assert reloaded.draw(name,1000)==Integer.parseInt(f[4]);
                rows++;
            }
            assert rows==6;
        }
        var root=Files.createTempDirectory("calcite-random-sequence");
        try {
            SavedWorldStartTest.setUp(root);
            try(var save=SavedWorldStart.open(root)) {
                var owner=save.prepareStockRandomSequences();
                var access=new Access(owner.values());
                assert key(StockRandomCommand.execute("random value 0..999 minecraft:quest",2,true,new StringTag("test"),access).orElseThrow())
                        .equals("commands.random.sample.success");
                assert !owner.values().packed().children().isEmpty();
                owner.checkpoint();
                assert !owner.values().dirty();
                assert StockRandomCommand.execute("random roll 1..8",0,true,new StringTag("test"),access).orElseThrow().isEmpty();
                assert key(access.packets).equals("commands.random.roll");
                assert StockRandomCommand.execute("random value 0..9 minecraft:quest",0,true,new StringTag("test"),access).isEmpty();
                assert key(StockRandomCommand.execute("random value 5",0,true,new StringTag("test"),access).orElseThrow())
                        .equals("commands.random.error.range_too_small");
            }
            try(var save=SavedWorldStart.open(root)) {
                var owner=save.prepareStockRandomSequences();
                assert owner.values().draw("minecraft:quest",1000)==647;
                owner.checkpoint();
                owner.values().reset("minecraft:quest");
                owner.checkpoint(); // native reset alone does not mark an otherwise clean sequence file.
            }
            try(var save=SavedWorldStart.open(root)) {
                var owner=save.prepareStockRandomSequences();
                assert owner.values().draw("minecraft:quest",1000)==258;
            }
        } finally {
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        var tree=StockCommandTree.player(2);
        assert CommandTreePacket.read(CommandTreePacket.write(tree)).nodes().size()==tree.nodes().size();
        var ordinary=StockCommandTree.ordinary(0);
        assert ordinary.nodes().stream().anyMatch(n->n.kind() instanceof CommandTreePacket.Literal l&&l.name().equals("random"));
    }
}
