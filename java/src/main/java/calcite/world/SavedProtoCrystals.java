package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Named End crystals in a saved, already decorated body. Lighting cannot add or reorder their rows. */
final class SavedProtoCrystals {
    private SavedProtoCrystals() {}

    static List<CompoundTag> named(ChunkNbtDocument doc,int minY,int maxY){
        if(!(doc.tag().children().get("entities") instanceof ListTag list)||list.elementType()!=10)return List.of();
        var rows=new ArrayList<CompoundTag>();
        var ids=new HashSet<IntArrayTag>();
        for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row))return List.of();
            var fields=row.children();
            if(!new StringTag("minecraft:end_crystal").equals(fields.get("id"))
                    ||fields.containsKey("calcite:seeded_uuid")||fields.containsKey("Passengers")
                    ||!(fields.get("UUID") instanceof IntArrayTag uuid)||uuid.value().length!=4
                    ||!ids.add(uuid)||uuid.equals(placeholder(doc.position(),rows.size()))
                    ||!(fields.get("Pos") instanceof ListTag xyz)||xyz.elements().size()!=3
                    ||!(xyz.elements().get(0) instanceof DoubleTag x)||!(xyz.elements().get(1) instanceof DoubleTag y)
                    ||!(xyz.elements().get(2) instanceof DoubleTag z)||!Double.isFinite(x.value())||!Double.isFinite(y.value())
                    ||!Double.isFinite(z.value())||Math.floor(x.value()/16)!=doc.position().x()
                    ||Math.floor(z.value()/16)!=doc.position().z()||y.value()<minY||y.value()>=maxY)return List.of();
            rows.add(row);
        }
        return List.copyOf(rows);
    }
    // generator.place_uuid: a parked placeholder is not a server-assigned identity.
    static IntArrayTag placeholder(ChunkPos pos,int index){
        var rng=new WorldgenRandom.Xoroshiro(pos.pack()^((long)index*0x9e3779b97f4a7c15L));
        long most=(rng.nextLong()&~0xf000L)|0x4000L,least=(rng.nextLong()&0x3fffffffffffffffL)|Long.MIN_VALUE;
        return new IntArrayTag(new int[]{(int)(most>>>32),(int)most,(int)(least>>>32),(int)least});
    }
    static List<CompoundTag> append(ItemEntityAnvil.Snapshot prior,List<CompoundTag> named)throws IOException{
        var ids=new HashSet<IntArrayTag>();
        for(var row:prior.entities()){
            var f=row.children();
            if(f.containsKey("Passengers")||!(f.get("UUID") instanceof IntArrayTag id)||id.value().length!=4||!ids.add(id))
                throw new IOException("unresolved entity identity in sidecar at "+prior.position());
        }
        var rows=new ArrayList<>(prior.entities());
        for(var row:named){
            if(!ids.add((IntArrayTag)row.children().get("UUID")))throw new IOException("saved proto UUID collision at "+prior.position());
            rows.add(row);
        }
        return List.copyOf(rows);
    }
}
