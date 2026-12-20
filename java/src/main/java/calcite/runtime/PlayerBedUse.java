package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Resolves both halves of a regular bed against the live level. */
final class PlayerBedUse {
    record Bed(BlockPos head, BlockPos foot, int headState, int footState, boolean occupied) {}
    private record State(String name, Map<String,String> properties) {}
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private PlayerBedUse() {}

    static Optional<Bed> resolve(LivePlayWorld world, BlockPos clicked) {
        var first=world.state(clicked);if(first.isEmpty())return Optional.empty();
        var state=describe(first.getAsInt());
        if(!state.name().startsWith("minecraft:")||!state.name().endsWith("_bed"))return Optional.empty();
        var dir=switch(state.properties().getOrDefault("facing","")){
            case "north"->new int[]{0,-1};case "south"->new int[]{0,1};
            case "east"->new int[]{1,0};case "west"->new int[]{-1,0};default->null;
        };
        if(dir==null)return Optional.empty();
        boolean head="head".equals(state.properties().get("part"));
        var h=head?clicked:new BlockPos(clicked.x()+dir[0],clicked.y(),clicked.z()+dir[1]);
        var f=new BlockPos(h.x()-dir[0],h.y(),h.z()-dir[1]);
        var hs=world.state(h);var fs=world.state(f);if(hs.isEmpty()||fs.isEmpty())return Optional.empty();
        var a=describe(hs.getAsInt());var b=describe(fs.getAsInt());
        if(!a.name().equals(state.name())||!b.name().equals(state.name())||!"head".equals(a.properties().get("part"))
                ||!"foot".equals(b.properties().get("part"))||!a.properties().get("facing").equals(b.properties().get("facing")))
            return Optional.empty();
        return Optional.of(new Bed(h,f,hs.getAsInt(),fs.getAsInt(),"true".equals(a.properties().get("occupied"))));
    }
    static int occupied(int state,boolean occupied){
        var d=describe(state);var props=new HashMap<String,Tag>();
        d.properties().forEach((key,value)->props.put(key,new StringTag(value)));
        props.put("occupied",new StringTag(Boolean.toString(occupied)));
        return REGISTRY.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(d.name()),"properties",new CompoundTag(props))));
    }
    private static State describe(int state){
        String text=REGISTRY.commandText(state);int start=text.indexOf('[');var properties=new HashMap<String,String>();
        if(start<0)return new State(text,Map.of());
        for(String part:text.substring(start+1,text.length()-1).split(",")){
            int split=part.indexOf('=');if(split>0)properties.put(part.substring(0,split),part.substring(split+1));
        }
        return new State(text.substring(0,start),properties);
    }
}
