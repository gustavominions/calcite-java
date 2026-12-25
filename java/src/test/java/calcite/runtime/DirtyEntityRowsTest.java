package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;

/** Grouping must not serialize eagerly or retain rows for clean columns. */
public final class DirtyEntityRowsTest {
    record Resident(ChunkPos column,int serial){}
    public static void main(String[] args)throws Exception {
        var a=new ChunkPos(-1,4);var b=new ChunkPos(5,-2);var clean=new ChunkPos(7,7);
        var visited=new ArrayList<Integer>();
        var rows=DirtyEntityRows.group(List.of(new Resident(a,1),new Resident(clean,2),
                new Resident(b,3),new Resident(a,4),new Resident(b,5)),Set.of(a,b),
                Resident::column,resident->{
                    visited.add(resident.serial());
                    if(resident.serial()==4)throw new IOException("deliberate save failure");
                    return new CompoundTag(Map.of("serial",new IntTag(resident.serial())));
                });
        if(!visited.isEmpty())throw new AssertionError("eager serializer");
        var cleanRows=new ArrayList<CompoundTag>();rows.append(clean,cleanRows);
        if(!visited.isEmpty()||!cleanRows.isEmpty())throw new AssertionError("clean column serialized");
        var out=new ArrayList<CompoundTag>();rows.append(b,out);
        if(!visited.equals(List.of(3,5))||out.size()!=2)throw new AssertionError("within-column order");
        try {rows.append(a,new ArrayList<>());throw new AssertionError("save failure ignored");}
        catch(IOException expected) {
            if(!expected.getMessage().equals("deliberate save failure"))throw expected;
        }
        if(!visited.equals(List.of(3,5,1,4)))throw new AssertionError("deferred failure order");
    }
}
