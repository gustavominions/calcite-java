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
    @FunctionalInterface interface FluidReceipt {void committed(BlockPos at,boolean pickup,int state);}
    private record NativeOwner(java.util.random.RandomGenerator levelRandom,LiveBlockPublications publications,
                               String dimension,int player,FluidReceipt receipt){}
    private NativeOwner nativeOwner;
    private boolean usedNative;
    void bindNative(java.util.random.RandomGenerator levelRandom,LiveBlockPublications publications,String dimension,
                    int player,FluidReceipt receipt){
        if(nativeOwner!=null||player<0)throw new IllegalStateException("stock bucket owner already bound");
        nativeOwner=new NativeOwner(java.util.Objects.requireNonNull(levelRandom),java.util.Objects.requireNonNull(publications),
                java.util.Objects.requireNonNull(dimension),player,java.util.Objects.requireNonNull(receipt));
    }
    boolean usedNative(){return usedNative;}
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
    private static boolean air(Description d){
        return d.name().equals("minecraft:air")||d.name().equals("minecraft:cave_air")||d.name().equals("minecraft:void_air");
    }
    private static boolean source(Description d){
        return "0".equals(d.properties().getOrDefault("level","0"));
    }
    private static boolean fixedContainer(Description d){
        return switch(d.name()){
            case "minecraft:kelp","minecraft:kelp_plant","minecraft:seagrass","minecraft:tall_seagrass" -> true;
            default -> false;
        };
    }
    private static boolean container(Description d){return d.properties().containsKey("waterlogged")||fixedContainer(d);}
    private static boolean acceptsWater(Description d,boolean creative){
        return d.properties().containsKey("waterlogged")&&!"double".equals(d.properties().get("type"))
                &&(!d.name().equals("minecraft:barrier")||creative);
    }
    /** A dry state that can stand wherever its wet state stood; survival-dependent
     * aquatic/attached shapes retain their previous owner rather than guessing drops. */
    private static boolean stableDrain(Description d){
        String name=d.name();
        return name.endsWith("_slab")||name.endsWith("_stairs")||name.endsWith("_fence")
                ||name.endsWith("_wall")||name.endsWith("_glass_pane")||name.endsWith("_candle")
                ||name.endsWith("campfire")||name.equals("minecraft:glass_pane")
                ||name.equals("minecraft:candle")||name.equals("minecraft:iron_bars")||name.equals("minecraft:barrier");
    }
    private static calcite.game.Vec3 center(BlockPos at){return new calcite.game.Vec3(at.x()+.5,at.y()+.5,at.z()+.5);}
    private boolean targetAllowed(BlockPos p,int minY,int maxY,Predicate<BlockPos> allowed){
        return p.y()>=minY&&p.y()<maxY&&allowed.test(p)&&world.state(p).isPresent();
    }
    /** Native ordinary BucketItem.use/emptyContents/pickupBlock for the current
     * admitted plain stock source/container path. Null keeps the existing
     * owner for an unsupported specialized waterlogged drain. No new replaceable
     * plant/drop, arbitrary item, or remote use surface is admitted. */
    private Boolean useNative(PlayerBlockUse.Interaction<Stack> click,boolean creative,int minY,int maxY,
                              Predicate<BlockPos> allowed,boolean onFace){
        var held=click.held();var hit=click.hit();var clicked=hit.pos();
        if(!targetAllowed(clicked,minY,maxY,allowed)||world.state(clicked).orElse(-1)!=click.state())return false;
        String item=StockItemData.name(held.item());
        boolean pickup=item.equals("minecraft:bucket"),isWater=item.equals("minecraft:water_bucket");
        var at=describe(click.state());BlockPos target=clicked;int old=click.state(),next=old;
        Stack result;String sound;boolean waterlog=false;
        if(pickup){
            boolean wet="true".equals(at.properties().get("waterlogged")),lavaSource=at.name().equals("minecraft:lava")&&source(at);
            boolean waterSource=at.name().equals("minecraft:water")&&source(at)||at.name().equals("minecraft:bubble_column");
            if(wet&&!acceptsWater(at,creative))return false;
            if(!wet&&!waterSource&&!lavaSource)return false;
            if(wet&&!stableDrain(at))return null;
            next=wet?waterlogged(at,false):air;
            result=bucket(lavaSource?"lava_bucket":"water_bucket");
            sound=lavaSource?"minecraft:item.bucket.fill_lava":"minecraft:item.bucket.fill";
        }else{
            // BucketItem first tries the clicked liquid container, otherwise
            // the hit face's neighbor; a sneaking container retries beside it.
            boolean into=isWater&&container(at);
            if(!into||click.player().shift()&&!air(at)||!acceptsWater(at,creative)){
                if(!onFace)return false;
                target=hit.face().neighbor(clicked);
                if(!targetAllowed(target,minY,maxY,allowed))return false;
                old=world.state(target).orElseThrow();at=describe(old);
            }
            if(isWater&&acceptsWater(at,creative)){
                waterlog=true;next=waterlogged(at,true);
            }else if(air(at)||at.name().equals(isWater?"minecraft:water":"minecraft:lava")){
                next=isWater?water:lava;
            }else return false;
            result=bucket("bucket");
            sound=isWater?"minecraft:item.bucket.empty":"minecraft:item.bucket.empty_lava";
        }
        var exchange=inventory.prepareBucketExchange(held,result,creative,pickup);
        if(exchange==null)return false;
        boolean evaporate=!pickup&&isWater&&ultrawarm;
        if(!evaporate){
            try{
                if(waterlog){
                    if(old!=next&&!blocks.bucketWaterlog(target,old,next))return false;
                }else if(old!=next){
                    int flags=pickup&&"true".equals(at.properties().get("waterlogged"))?3:11;
                    if(world.replace(target,next,flags).isEmpty())return false;
                    if(!pickup)blocks.fluidPlaced(target,next);
                }
            }catch(IOException failure){throw new UncheckedIOException(failure);}
        }
        if(evaporate){
            float a=nativeOwner.levelRandom.nextFloat(),b=nativeOwner.levelRandom.nextFloat();
            var p=center(target);
            nativeOwner.publications.stockBucketSound(nativeOwner.dimension,p,"minecraft:block.fire.extinguish",
                    PlaySoundPackets.Source.BLOCKS,.5F,2.6F+(a-b)*.8F,nativeOwner.player);
            nativeOwner.publications.particles(nativeOwner.dimension,new calcite.wire.PlayParticlePackets.Update(
                    new calcite.wire.PlayParticlePackets.Particle(calcite.wire.PlayParticlePackets.Type.LARGE_SMOKE,
                            calcite.wire.PlayParticlePackets.Simple.INSTANCE),false,false,target.x(),target.y(),target.z(),
                    1,1,1,0,0,0,8,calcite.wire.PlayParticlePackets.Randomization.ALTERNATIVE));
        }else{
            var position=pickup?click.player().feet():center(target);
            nativeOwner.publications.stockBucketSound(nativeOwner.dimension,position,sound,
                    pickup?PlaySoundPackets.Source.PLAYERS:PlaySoundPackets.Source.BLOCKS,1F,1F,nativeOwner.player);
            nativeOwner.receipt.committed(target,pickup,world.state(target).orElseThrow());
        }
        exchange.run();inventory.countUsed(held.item());
        return true;
    }
    boolean use(PlayerBlockUse.Interaction<Stack> click,boolean creative,int minY,int maxY,
                Predicate<BlockPos> allowed,boolean onFace,Consumer<byte[]> output){
        usedNative=false;
        Stack held=click.held();
        if(!supports(held)||!held.equals(inventory.held()))return false;
        if(nativeOwner!=null&&held.patch().isEmpty()){
            Boolean accepted=useNative(click,creative,minY,maxY,allowed,onFace);
            if(accepted!=null){usedNative=accepted;return accepted;}
        }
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
