package calcite.runtime;

import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayWorldPackets;
import calcite.wire.PlayWorldPackets.SectionBlock;
import calcite.wire.PlayWorldPackets.SectionPosition;
import calcite.wire.PlayWorldPackets.SectionUpdate;
import calcite.world.BlockPos;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.LiveChunkEditor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Coalesces persisted block and light changes until the cohort's next publication phase. */
public final class LiveBlockPublications {
    private record ColumnKey(String dimension, ChunkPos position) {}
    record Packet(String dimension,ChunkPos column,boolean light,byte[] body) {}
    @FunctionalInterface interface Audience {
        boolean sees(String dimension,ChunkPos column,boolean light);
    }
    static List<byte[]> packetsFor(List<Packet> changes,Audience audience) {
        var bodies=new ArrayList<byte[]>();
        for(var change:changes)if(audience.sees(change.dimension(),change.column(),change.light()))bodies.add(change.body());
        return bodies;
    }
    private final LinkedHashMap<ColumnKey,Column> columns=new LinkedHashMap<>();
    private Thread owner;

    private static final class Column {
        ChunkPacket.Light light;
        final BitSet skySections = new BitSet(), blockSections = new BitSet();
        final TreeMap<Integer,Section> sections=new TreeMap<>();
    }

    /** Install this sink in the dimension's LiveSimulationHooks factory. */
    public Consumer<LiveChunkEditor.Edit> sink(String dimension) {
        Objects.requireNonNull(dimension);
        return edit -> publish(dimension, edit);
    }

    private void publish(String dimension, LiveChunkEditor.Edit edit) {
        checkOwner();
        var block=edit.block();
        var pos=BlockPos.unpack(block.packedPosition());
        columns.computeIfAbsent(new ColumnKey(dimension,pos.chunk()),ignored->new Column())
                .sections.computeIfAbsent(pos.y()>>4,ignored->new Section())
                .put(SectionBlock.index(pos),block.stateId());
        for(var change:edit.changes()) {
            var column=columns.get(new ColumnKey(dimension,change.position()));
            if(column!=null&&column.light!=null) column.light=change.packet().light();
        }
        for(var change:edit.lights()) {
            var column=columns.computeIfAbsent(new ColumnKey(dimension,change.position()),ignored->new Column());
            column.light=change.snapshot();
            change.sky().forEach(column.skySections::set);
            change.block().forEach(column.blockSections::set);
        }
    }

    List<Packet> drain() throws IOException {
        checkOwner();
        var result=new ArrayList<Packet>(columns.size());
        for(var entry:columns.entrySet()){
            var key=entry.getKey();
            var column=entry.getValue();
            if(column.light!=null)
                result.add(new Packet(key.dimension(),key.position(),true,new ChunkPacket.LightUpdate(key.position(),
                        column.light.sections(column.skySections,column.blockSections)).encode()));
            for(var section:column.sections.entrySet()){
                var pos=new SectionPosition(key.position().x(),section.getKey(),key.position().z());
                var changes=section.getValue().blocks();
                byte[] wire;
                if(changes.size()==1){
                    var block=changes.getFirst();
                    wire=PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Update(
                            pos.block(block.index()).pack(),block.stateId()));
                }else wire=PlayWorldPackets.writeSectionBlocks(new SectionUpdate(pos,changes));
                result.add(new Packet(key.dimension(),key.position(),false,wire));
            }
        }
        columns.clear();
        return List.copyOf(result);
    }

    /** The original's section position set visits zero first, then buckets from last to first. */
    private static final class Section {
        private short[] index=new short[32];
        private int[] state=new int[32];
        private int count,zeroState;
        private boolean zero;

        void put(int key,int value){
            if(key==0){
                zeroState=value;
                if(zero)return;
                zero=true;
            }else{
                int slot=slot(key,index);
                state[slot]=value;
                if(index[slot]!=0)return;
                index[slot]=(short)key;
            }
            if(count++>=index.length*3/4)grow();
        }

        List<SectionBlock> blocks(){
            var out=new ArrayList<SectionBlock>(count);
            if(zero)out.add(new SectionBlock(0,zeroState));
            for(int i=index.length-1;i>=0;i--)
                if(index[i]!=0)out.add(new SectionBlock(index[i],state[i]));
            return out;
        }

        private void grow(){
            var keys=new short[index.length<<1];
            var values=new int[keys.length];
            for(int i=index.length-1;i>=0;i--){
                if(index[i]==0)continue;
                int slot=slot(index[i],keys);
                keys[slot]=index[i];
                values[slot]=state[i];
            }
            index=keys;
            state=values;
        }

        private static int slot(int key,short[] keys){
            int hash=key*0x9e3779b9;
            int mask=keys.length-1;
            int at=(hash^(hash>>>16))&mask;
            while(keys[at]!=0&&keys[at]!=key)at=(at+1)&mask;
            return at;
        }
    }

    private void checkOwner() {
        if (owner == null) owner = Thread.currentThread();
        if (owner != Thread.currentThread()) throw new IllegalStateException("block publications belong to the world owner");
    }
}
