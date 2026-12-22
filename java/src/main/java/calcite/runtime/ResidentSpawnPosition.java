package calcite.runtime;

import java.io.IOException;
import java.util.zip.GZIPInputStream;

/** Calx on-ground placement for the seven resident stock types, before entity-box collision. */
final class ResidentSpawnPosition {
    // Floor/empty bits are intersected across shulker lid and moving-piston shapes.
    // Where the live shape could change the answer we reject, rather than assume a closed lid.
    private static final int COUNT=37840;
    private static final byte[] STATES=load("resident-spawn-states",COUNT);
    private static final byte[] CONDUCTORS=load("resident-conductors",(COUNT+7)/8);
    private ResidentSpawnPosition(){}
    private static byte[] load(String name,int length){
        var resource=ResidentSpawnPosition.class.getResourceAsStream("/calcite/world/"+name+"-26.4.1.bin.gz");
        if(resource==null)throw new IllegalStateException("missing resident spawn states");
        try(var in=new GZIPInputStream(resource)){
            var bytes=in.readNBytes(length+1);
            if(bytes.length!=length)throw new IOException("invalid resident spawn state count");
            return bytes;
        }catch(IOException error){throw new ExceptionInInitializerError(error);}
    }
    static boolean conductor(int state,float lidProgress){
        return state>=0&&state<COUNT&&(CONDUCTORS[state>>>3]&(1<<(state&7)))!=0&&(!lidded(state)||lidProgress<=0);
    }
    static boolean lidded(int state){return state>=0&&state<COUNT&&(STATES[state]&128)!=0;}
    static boolean lidSupport(int state,boolean notClosed){return (STATES[state]&(notClosed?64:32))!=0;}
    static boolean fullCollision(int state){return (STATES[state]&16)!=0;}
    static boolean allows(String type,int floor,int feet,int head){return allows(type,floor,feet,head,null);}
    static boolean allows(String type,int floor,int feet,int head,Boolean floorLidOpen){
        int shift=switch(type){
            case "minecraft:cow","minecraft:pig","minecraft:chicken","minecraft:sheep","minecraft:mooshroom","minecraft:zombie" -> 0;
            case "minecraft:blaze" -> 2;
            default -> -1;
        };
        if(shift<0||floor<0||floor>=COUNT||feet<0||feet>=COUNT||head<0||head>=COUNT)return false;
        boolean support=floorLidOpen==null?(STATES[floor]&(1<<shift))!=0:lidSupport(floor,floorLidOpen);
        return support&&(STATES[feet]&(2<<shift))!=0&&(STATES[head]&(2<<shift))!=0;
    }
}
