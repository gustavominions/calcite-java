package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

/** Original structure registry order and reference-key scan order at the terrain boundary. */
final class StructureReferences {
    private record Entry(int adaptation,List<StructureStarts.Piece> pieces) {}
    private record Ref(long key,Entry value) {}
    private record Ordered(String name,List<Ref> refs) {}
    private final List<Ordered> references;
    private final StructureBeardifier adjustment;

    StructureReferences(StructureAssets assets,StructureStarts starts,int cx,int cz) {
        int x=cx<<4,z=cz<<4;
        var byStructure=new HashMap<String,HashMap<Long,Entry>>();
        var orders=new HashMap<String,OrderedKeys>();
        for(int sx=cx-8;sx<cx+9;sx++) for(int sz=cz-8;sz<cz+9;sz++) {
            for(var start:starts.startsAt(sx,sz)) {
                String name=start.id();
                int adapt=switch(String.valueOf(assets.definition(name).get("terrain_adaptation"))) {
                    case "bury" -> StructureBeardifier.BURY;
                    case "beard_thin" -> StructureBeardifier.THIN;
                    case "beard_box" -> StructureBeardifier.BEARD_BOX;
                    case "encapsulate" -> StructureBeardifier.ENCAPSULATE;
                    default -> 0;
                };
                StructureStarts.Box box=null;
                for(var piece:start.pieces()) box=StructureBeardifier.enclose(box,piece.box());
                if(box==null||!touches(box,x,z,adapt==0?0:12)) continue;
                long key=(Integer.toUnsignedLong(sx))|((long)sz<<32);
                var set=orders.computeIfAbsent(name,unused->new OrderedKeys());
                set.add(key);
                byStructure.computeIfAbsent(name,unused->new HashMap<>()).put(key,new Entry(adapt,start.pieces()));
            }
        }
        var rigids=new ArrayList<StructureBeardifier.Rigid>();
        var junctions=new ArrayList<StructureBeardifier.Point>();
        var refs=new ArrayList<Ordered>();
        for(String name:assets.registryOrder()) {
            var sample=byStructure.get(name);
            if(sample==null) continue;
            var order=new ArrayList<Ref>();
            for(long key:orders.get(name).values()) {
                var hit=sample.get(key);
                order.add(new Ref(key,hit));
                if(hit.adaptation!=0)
                    for(var piece:hit.pieces) gather(piece,hit.adaptation,x,z,rigids,junctions);
            }
            refs.add(new Ordered(name,List.copyOf(order)));
        }
        references=List.copyOf(refs);
        adjustment=new StructureBeardifier(rigids,junctions);
    }

    StructureBeardifier adjustment() { return adjustment; }

    CompoundTag saved() {
        var fields=new LinkedHashMap<String,Tag>();
        for(var rule:references) {
            long[] keys=new long[rule.refs.size()];
            for(int i=0;i<keys.length;i++) keys[i]=rule.refs.get(i).key;
            fields.put(rule.name,new LongArrayTag(keys));
        }
        return new CompoundTag(fields);
    }

    List<StructureStarts.Start> startsFor(String name,StructureStarts starts) {
        for(var rule:references) if(rule.name.equals(name)) {
            var result=new ArrayList<StructureStarts.Start>();
            for(var ref:rule.refs) {
                int x=(int)ref.key,z=(int)(ref.key>>32);
                for(var start:starts.startsAt(x,z)) if(start.id().equals(name)) result.add(start);
            }
            return List.copyOf(result);
        }
        return List.of();
    }

    void write(DataOutputStream out) throws IOException {
        out.writeInt(references.size());
        for(var rule:references) {
            out.writeUTF(rule.name);
            out.writeInt(rule.refs.size());
            for(var ref:rule.refs) out.writeLong(ref.key);
        }
    }

    static void gather(StructureStarts.Piece piece,int adaptation,int x,int z,
                       List<StructureBeardifier.Rigid> rigid,List<StructureBeardifier.Point> joints) {
        if(!touches(piece.box(),x,z,12)) return;
        var data=piece.extra();
        if(!(data.get("pool_element") instanceof CompoundTag element)) {
            rigid.add(new StructureBeardifier.Rigid(piece.box(),adaptation,0));
            return;
        }
        if(!(element.children().get("projection") instanceof StringTag projection))
            throw new IllegalArgumentException("jigsaw piece has no saved projection");
        if("rigid".equals(projection.value()))
            rigid.add(new StructureBeardifier.Rigid(piece.box(),adaptation,((IntTag)data.get("ground_level_delta")).value()));
        if(data.get("junctions") instanceof ListTag junctions) for(var candidate:junctions.elements()) {
            if(!(candidate instanceof CompoundTag junction)) throw new IllegalArgumentException("non-compound jigsaw junction");
            int nx=((IntTag)junction.children().get("source_x")).value(),nz=((IntTag)junction.children().get("source_z")).value();
            if(nx>x-12&&nx<x+27&&nz>z-12&&nz<z+27)
                joints.add(new StructureBeardifier.Point(nx,((IntTag)junction.children().get("source_ground_y")).value(),nz));
        }
    }

    private static boolean touches(StructureStarts.Box b,int x,int z,int extra) {
        return b.maxX()>=x-extra&&b.minX()<=x+15+extra&&b.maxZ()>=z-extra&&b.minZ()<=z+15+extra;
    }

    /** Default fastutil open-address shape with zero slot and reverse table traversal. */
    static final class OrderedKeys {
        private long[] table;
        OrderedKeys() { table=new long[32]; }
        OrderedKeys(int expected) {
            int size=2;
            while(size*0.75 < expected)size<<=1;
            table=new long[size];
        }
        private int count;
        private boolean zero;
        void add(long key) {
            if(key==0) {
                if(zero) return;
                zero=true;
            } else if(!put(table,key)) return;
            if(count++>=Math.min(table.length-1,((table.length*3)+3)/4)) {
                int size=2;
                while(size<(count+1)/.75) size<<=1;
                var moved=new long[size];
                for(int p=table.length-1;p>=0;p--) if(table[p]!=0) put(moved,table[p]);
                table=moved;
            }
        }
        List<Long> values() {
            var list=new ArrayList<Long>();
            if(zero) list.add(0L);
            for(int p=table.length-1;p>=0;p--) if(table[p]!=0) list.add(table[p]);
            return List.copyOf(list);
        }
        private static boolean put(long[] target,long key) {
            long h=key*-7046029254386353131L; h^=h>>>32; h^=h>>>16;
            int mask=target.length-1,p=(int)h&mask;
            while(target[p]!=0) {
                if(target[p]==key) return false;
                p=(p+1)&mask;
            }
            target[p]=key; return true;
        }
    }
}
