package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayerBlockUse;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.concurrent.ThreadLocalRandom;

/** Ordinary source buckets, including waterlogged blocks and Nether evaporation. */
final class LiveBucketUse {
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final StockPlayInventoryOwner inventory;
    private final boolean ultrawarm;
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    private final int air=state("air"),water=state("water"),lava=state("lava");
    private record Description(String name,Map<String,String> properties) {}

    LiveBucketUse(LivePlayWorld world,LiveBlockUpdates blocks,StockPlayInventoryOwner inventory,boolean ultrawarm){
        this.world=world;this.blocks=blocks;this.inventory=inventory;this.ultrawarm=ultrawarm;
    }
    boolean supports(Stack stack) {
        if(stack==null)return false;
        return switch(StockItemData.name(stack.item())){
            case "minecraft:bucket","minecraft:water_bucket","minecraft:lava_bucket" -> true;
            default -> false;
        };
    }
    private int state(String name){return registry.blockStates().decode(new StringTag("minecraft:"+name));}
    private Description describe(int state) {
        String text=registry.commandText(state);
        int bracket=text.indexOf('[');
        if(bracket<0)return new Description(text,Map.of());
        var props=new HashMap<String,String>();
        for(String part:text.substring(bracket+1,text.length()-1).split(",")){
            int split=part.indexOf('=');
            if(split>0)props.put(part.substring(0,split),part.substring(split+1));
        }
        return new Description(text.substring(0,bracket),Map.copyOf(props));
    }
    private int waterlogged(Description description,boolean value) {
        var props=new HashMap<String,calcite.wire.NbtCodec.Tag>();
        description.properties().forEach((key,old)->props.put(key,new StringTag(old)));
        props.put("waterlogged",new StringTag(Boolean.toString(value)));
        return registry.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(description.name()),
                "properties",new CompoundTag(props))));
    }
    private static Stack bucket(String name){return new Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    boolean use(PlayerBlockUse.Interaction<Stack> click,boolean creative,int minY,int maxY,
                Predicate<BlockPos> allowed,boolean onFace,Consumer<byte[]> output){
        Stack held=click.held();
        if(!supports(held)||!held.equals(inventory.held()))return false;
        String item=StockItemData.name(held.item());
        var hit=click.hit();var clicked=hit.pos();
        Description at=describe(click.state());
        boolean pickup=item.equals("minecraft:bucket"), isWater=item.equals("minecraft:water_bucket");
        BlockPos target=clicked;
        int next;
        Stack result;
        String sound;
        if(pickup){
            boolean wet="true".equals(at.properties().get("waterlogged"));
            boolean source="0".equals(at.properties().getOrDefault("level","0"));
            boolean waterSource=at.name().equals("minecraft:water")&&source
                    ||at.name().equals("minecraft:bubble_column");
            boolean lavaSource=at.name().equals("minecraft:lava")&&source;
            if(!wet&&!waterSource&&!lavaSource)return false;
            next=wet?waterlogged(at,false):air;
            result=bucket(lavaSource?"lava_bucket":"water_bucket");
            sound=lavaSource?"minecraft:item.bucket.fill_lava":"minecraft:item.bucket.fill";
        }else{
            if(isWater&&"false".equals(at.properties().get("waterlogged")))next=waterlogged(at,true);
            else{
                boolean replaceable=at.name().equals("minecraft:air")||at.name().equals("minecraft:cave_air")
                        ||at.name().equals("minecraft:void_air")
                        ||at.name().equals(isWater?"minecraft:water":"minecraft:lava")
                        &&!"0".equals(at.properties().getOrDefault("level","0"));
                if(!replaceable){
                    if(!onFace)return false;
                    target=hit.face().neighbor(clicked);
                    var state=world.state(target);
                    if(state.isEmpty())return false;
                    Description dest=describe(state.getAsInt());
                    boolean empty=dest.name().equals("minecraft:air")||dest.name().equals("minecraft:cave_air")
                            ||dest.name().equals("minecraft:void_air")
                            ||dest.name().equals(isWater?"minecraft:water":"minecraft:lava")
                            &&!"0".equals(dest.properties().getOrDefault("level","0"));
                    if(isWater&&"false".equals(dest.properties().get("waterlogged")))next=waterlogged(dest,true);
                    else if(empty)next=isWater?water:lava;
                    else return false;
                }else next=isWater?water:lava;
            }
            result=bucket("bucket");
            sound=isWater?"minecraft:item.bucket.empty":"minecraft:item.bucket.empty_lava";
        }
        if(target.y()<minY||target.y()>=maxY||!allowed.test(target))return false;
        var exchange=inventory.prepareBucketExchange(held,result,creative,pickup);
        if(exchange==null)return false;
        boolean evaporate=!pickup&&isWater&&ultrawarm;
        if(!evaporate){
            try{if(world.replace(target,next).isEmpty())return false;}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            if(!pickup)blocks.fluidPlaced(target,next);
        }else sound="minecraft:block.fire.extinguish";
        exchange.run();
        inventory.countUsed(held.item());
        try{
            output.accept(new PlaySoundPackets.At(new PlaySoundPackets.Direct(sound,Optional.empty()),
                    PlaySoundPackets.Source.BLOCKS,PlaySoundPackets.Position.fromBlocks(target.x()+.5,target.y()+.5,target.z()+.5),
                    1,1,ThreadLocalRandom.current().nextLong()).encode());
        }catch(ProtocolException failure){throw new UncheckedIOException(failure);}
        return true;
    }
}
