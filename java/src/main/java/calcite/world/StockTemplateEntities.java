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
        place(entity,region,x,y,z,turn,true);
    }

    static void place(StockStructureTemplates.EntityAnchor entity,FeatureRegion region,int x,int y,int z,int turn,
                      boolean finalize) {
        place(entity,region,x,y,z,turn,finalize,false);
    }

    static void place(StockStructureTemplates.EntityAnchor entity,FeatureRegion region,int x,int y,int z,int turn,
                      boolean finalize,boolean bastion) {
        place(entity,region,x,y,z,turn,finalize,bastion,false,null);
    }

    static void placeLoadedIgloo(StockStructureTemplates.EntityAnchor entity,FeatureRegion region,int x,int y,int z,int turn){
        place(entity,region,x,y,z,turn,false,false,true,null);
    }

    static void placeVillageZombie(StockStructureTemplates.EntityAnchor entity,FeatureRegion region,int x,int y,int z,int turn,
                                   String template){
        place(entity,region,x,y,z,turn,true,false,false,template);
    }

    private static void place(StockStructureTemplates.EntityAnchor entity,FeatureRegion region,int x,int y,int z,int turn,
                              boolean finalize,boolean bastion,boolean loadedIgloo,String villageZombie) {
        var source=entity.data().children();
        if(!(source.get("id") instanceof StringTag id)){
            if(loadedIgloo||villageZombie!=null)throw new UnsupportedOperationException("stock mob anchor has no entity id");
            return;
        }
        boolean mob=StockStructureMobs.supports(id.value());
        if(!mob&&!SUPPORTED.contains(id.value())&&!( !finalize&&id.value().equals("minecraft:zombie_villager")))
            throw new UnsupportedOperationException("template mob finalization: "+id.value());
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
        float angle=wrap(yaw);
        float turned=switch(turn){case 1 -> angle+90f;case 2 -> angle+180f;case 3 -> angle+270f;default -> angle;};
        yaw=turned+(angle-yaw);
        pitch=Math.clamp(pitch%360,-90,90);
        boolean frame=id.value().equals("minecraft:item_frame")||id.value().equals("minecraft:glow_item_frame");
        boolean painting=id.value().equals("minecraft:painting");
        if(frame||painting){
            int dir=byteNumber(tags.get(frame?"Facing":"facing"));
            if(frame)dir=Math.abs(dir%6);
            else dir=switch(Math.abs(dir%4)){case 0 -> 3;case 1 -> 4;case 2 -> 2;default -> 5;};
            int next=rotate(dir,turn);
            int facing=switch(next){case 3 -> 0;case 4 -> 1;case 2 -> 2;case 5 -> 3;default -> 0;};
            float snapped=facing*90f;
            if(frame) {
                tags.put("Facing",new ByteTag((byte)next));
                float wrapped=wrap(snapped);
                float rotated=switch(turn){case 1 -> wrapped+270f;case 2 -> wrapped+180f;case 3 -> wrapped+90f;default -> wrapped;};
                yaw=rotated+(wrapped-snapped);
            } else {
                tags.put("facing",new ByteTag((byte)facing));
                yaw=snapped;
            }
        }
        var at=new FeatureRegion.Pos((int)Math.floor(rx),(int)Math.floor(ry),(int)Math.floor(rz));
        if(tags.containsKey("block_pos")){
            boolean snap=frame||painting||id.value().equals("minecraft:leash_knot")||id.value().equals("minecraft:cushion");
            if(snap)tags.put("block_pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
            else {
                int[] anchor=StructureStarts.transform(entity.x(),entity.z(),turn,0,0);
                tags.put("block_pos",new IntArrayTag(new int[]{x+anchor[0],y+entity.y(),z+anchor[1]}));
            }
        }
        tags.put("Pos",new ListTag(6,List.of(new DoubleTag(rx),new DoubleTag(ry),new DoubleTag(rz))));
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        if(loadedIgloo){
            if(!StockStructureMobs.placeLoadedIglooMob(region,at,id.value(),source,rx,ry,rz,yaw,pitch))
                throw new UnsupportedOperationException("unsupported stock igloo loaded mob: "+id.value());
            return;
        }
        if(villageZombie!=null){
            if(!StockStructureMobs.placeVillageZombie(region,at,id.value(),source,rx,ry,rz,yaw,pitch,villageZombie))
                throw new UnsupportedOperationException("unsupported stock abandoned village anchor");
            return;
        }
        if(finalize&&mob&&StockStructureMobs.placeSavedStockMob(region,at,id.value(),source,rx,ry,rz,yaw,pitch,bastion))return;
        if(parkedStockAnchor(id.value())){
            // Native place_entity keeps these raw non-mob rows without UUID;
            // the detached handoff assigns the native chunk/ordinal placeholder.
            region.addParkedStockTemplateEntity(at,new CompoundTag(tags));
            return;
        }
        UUID uuid=mob&&finalize?StockStructureMobs.finish(id.value(),tags,region,rx,ry,rz):UUID.randomUUID();
        long hi=uuid.getMostSignificantBits(),lo=uuid.getLeastSignificantBits();
        tags.put("UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}));
        region.addEntity(at,new CompoundTag(tags));
    }
    static boolean parkedStockAnchor(String id){
        return id.equals("minecraft:cushion")||id.equals("minecraft:armor_stand");
    }
    private static int rotate(int dir,int turn) {
        int[] order={2,5,3,4};
        for(int i=0;i<4;i++)if(order[i]==dir)return order[(i+turn)&3];
        return dir;
    }
    private static int byteNumber(Tag tag) {
        Number number=ChunkSidecarNbt.number(tag);
        if(number==null)return 0;
        if(tag instanceof FloatTag||tag instanceof DoubleTag)
            return (int)Math.clamp(Math.floor(number.doubleValue()),Byte.MIN_VALUE,Byte.MAX_VALUE);
        return number.byteValue();
    }
    private static float number(Tag tag) {
        Number number=ChunkSidecarNbt.number(tag);
        float value=number==null?0f:number.floatValue();
        return value==0f?0f:value;
    }
    private static float wrap(float a){a%=360;if(a>=180)a-=360;if(a< -180)a+=360;return a;}
}
