package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Collision pieces of the live piston block entity for a spawn with no pushing entity. */
record ResidentPistonShape(int moved,int facing,float progress,boolean extending,boolean source){
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final String[] DIR={"down","up","north","south","west","east"};
    private static final int MOVING=REG.blockTypeId("minecraft:moving_piston"),
            BASE=REG.blockTypeId("minecraft:piston"),STICKY=REG.blockTypeId("minecraft:sticky_piston");

    static boolean moving(int state){
        return state>=0&&state<REG.blockStates().size()&&REG.blockType(state)==MOVING;
    }
    static ResidentPistonShape read(CompoundTag entity){
        if(entity==null)return null;
        var n=entity.children();
        if(!new StringTag("minecraft:piston").equals(n.get("id")))return null;
        Tag block=n.get("blockState");
        // Also accept the Name/Properties format written by the existing Java piston owner.
        if(block instanceof CompoundTag held&&held.children().get("Name") instanceof StringTag name){
            var props=held.children().get("Properties");
            block=props instanceof CompoundTag?new CompoundTag(Map.of("id",name,"properties",props)):name;
        }
        int moved=0;
        try{if(block!=null)moved=REG.blockStates().decode(block);}catch(IllegalArgumentException ignored){}
        Number direction=SavedPlayerPosition.number(n.get("facing")),fraction=SavedPlayerPosition.number(n.get("progress"));
        float progress=fraction==null?0:fraction.floatValue();
        if(!(progress>=0&&progress<=1))return null;
        int side=direction==null?0:Math.abs(((byte)direction.intValue())%6);
        return new ResidentPistonShape(moved,side,progress,flag(n.get("extending")),flag(n.get("source")));
    }
    private static boolean flag(Tag raw){
        Number n=SavedPlayerPosition.number(raw);
        if(n==null)return false;
        if(n instanceof Float||n instanceof Double)return (int)Math.clamp(Math.floor(n.doubleValue()),-128,127)!=0;
        return n.byteValue()!=0;
    }
    private boolean base(){int id=REG.blockType(moved);return id==BASE||id==STICKY;}
    boolean whole(){
        if(progress<1)return false;
        return source?!extending&&base():ResidentSpawnPosition.fullCollision(moved);
    }
    record Piece(int state,double x,double y,double z){}
    List<Piece> pieces(){
        var out=new ArrayList<Piece>(2);
        if(!extending&&source&&base()){
            // Preserve the moved state's facing (it is not read from the motion).
            var props=new java.util.LinkedHashMap<String,Tag>();
            if(REG.blockStates().encode(moved) instanceof CompoundTag data
                    &&data.children().get("properties") instanceof CompoundTag prior)props.putAll(prior.children());
            props.put("extended",new StringTag("true"));
            int extended=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(REG.blockName(REG.blockType(moved))),
                    "properties",new CompoundTag(props))));
            out.add(new Piece(extended,0,0,0));
        }
        int moving=source?state("minecraft:piston_head","short",Boolean.toString(extending!=(1F-progress<.25F)),DIR[facing]):moved;
        float t=extending?progress-1F:1F-progress;
        out.add(new Piece(moving,(facing==5?1:facing==4?-1:0)*t,(facing==1?1:facing==0?-1:0)*t,(facing==3?1:facing==2?-1:0)*t));
        return out;
    }
    private static int state(String name,String property,String value,String facing){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(name),"properties",
                new CompoundTag(Map.of("facing",new StringTag(facing),property,new StringTag(value))))));
    }
    List<Aabb> boxes(MovementShapeCatalog shapes){
        var out=new ArrayList<Aabb>();
        for(var p:pieces())for(var b:shapes.byState(p.state()).boxes())out.add(b.move(p.x(),p.y(),p.z()));
        return out;
    }
}
