package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Placement and rotation of stock template entities. */
final class StockTemplateEntities {
    private static final Set<String> SUPPORTED=Set.of("minecraft:painting","minecraft:item_frame",
            "minecraft:glow_item_frame","minecraft:armor_stand","minecraft:leash_knot","minecraft:cushion");
    private StockTemplateEntities() {}

    static void place(StockStructureTemplates.EntityAnchor entity,FeatureRegion region,int x,int y,int z,int turn) {
        var source=entity.data().children();
        if(!(source.get("id") instanceof StringTag id))return;
        boolean mob=StockStructureMobs.supports(id.value());
        if(!mob&&!SUPPORTED.contains(id.value()))throw new UnsupportedOperationException("template mob finalization: "+id.value());
        if(source.get("Passengers") instanceof ListTag passengers&&!passengers.elements().isEmpty())
            throw new UnsupportedOperationException("template entity passengers: "+id.value());
        double px=entity.px(),pz=entity.pz();
        double rx=switch(turn){case 1 -> 1-pz;case 2 -> 1-px;case 3 -> pz;default -> px;};
        double rz=switch(turn){case 1 -> px;case 2 -> 1-pz;case 3 -> 1-px;default -> pz;};
        rx+=x;double ry=entity.py()+y;rz+=z;
        var tags=new LinkedHashMap<String,Tag>(source);
        tags.remove("Passengers");tags.remove("UUID");
        float yaw=0,pitch=0;
        if(tags.get("Rotation") instanceof ListTag rot&&rot.elements().size()==2){
            yaw=number(rot.elements().get(0));pitch=number(rot.elements().get(1));
        }
        yaw=wrap(yaw)+90*turn;
        pitch=Math.clamp(pitch%360,-90,90);
        boolean frame=id.value().equals("minecraft:item_frame")||id.value().equals("minecraft:glow_item_frame");
        boolean painting=id.value().equals("minecraft:painting");
        if(frame||painting){
            int dir=tags.get(frame?"Facing":"facing") instanceof ByteTag b?b.value():0;
            if(frame)dir=Math.abs(dir%6);
            else dir=switch(Math.abs(dir%4)){case 0 -> 3;case 1 -> 4;case 2 -> 2;default -> 5;};
            int next=rotate(dir,turn);
            int facing=switch(next){case 3 -> 0;case 4 -> 1;case 2 -> 2;case 5 -> 3;default -> 0;};
            if(frame){tags.put("Facing",new ByteTag((byte)next));yaw=wrap(facing*90)+(switch(turn){case 1 -> 270;case 2 -> 180;case 3 -> 90;default -> 0;});}
            else {tags.put("facing",new ByteTag((byte)facing));yaw=facing*90;}
        }
        if(tags.containsKey("block_pos"))tags.put("block_pos",new IntArrayTag(new int[]{(int)Math.floor(rx),(int)Math.floor(ry),(int)Math.floor(rz)}));
        tags.put("Pos",new ListTag(6,List.of(new DoubleTag(rx),new DoubleTag(ry),new DoubleTag(rz))));
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        UUID uuid=mob?StockStructureMobs.finish(id.value(),tags,region,rx,ry,rz):UUID.randomUUID();long hi=uuid.getMostSignificantBits(),lo=uuid.getLeastSignificantBits();
        tags.put("UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}));
        region.addEntity(new FeatureRegion.Pos((int)Math.floor(rx),(int)Math.floor(ry),(int)Math.floor(rz)),new CompoundTag(tags));
    }
    private static int rotate(int dir,int turn) {
        int[] order={2,5,3,4};
        for(int i=0;i<4;i++)if(order[i]==dir)return order[(i+turn)&3];
        return dir;
    }
    private static float number(Tag t) {return t instanceof FloatTag n?n.value():0;}
    private static float wrap(float a){a%=360;if(a>=180)a-=360;if(a< -180)a+=360;return a;}
}
