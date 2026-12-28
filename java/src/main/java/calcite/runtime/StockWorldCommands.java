package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.CommandBlockProperties;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** Block commands on the ticketed live world. All writes use the normal lighting and publication path. */
public final class StockWorldCommands {
    private StockWorldCommands() {}
    private static final VanillaWorldRegistries BLOCKS=VanillaWorldRegistries.v26_4_1();
    private static final int LIMIT=32768;

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,PreparedCohortService.TicketedWorld world)throws IOException {
        if(source==null||permission<2||permission>4||!positional(command))return Optional.empty();
        return executeAt(command,permission,feedback,StockCommandPose.player(source),world);
    }
    static boolean positional(String command){
        return command.startsWith("setblock ")||command.startsWith("fill ")||command.startsWith("clone ");
    }
    public static Optional<List<byte[]>> executeAt(String command,int permission,boolean feedback,
            StockCommandPose source,PreparedCohortService.TicketedWorld world)throws IOException{
        return outcomeAt(command,permission,feedback,source,world,false).map(WorldOutcome::packets);
    }
    /** Native result is taken at the actual mutation, never decoded from translated feedback. */
    public record WorldOutcome(boolean success,int result,List<byte[]> packets){
        public WorldOutcome{packets=List.copyOf(packets);}
    }
    private static Optional<WorldOutcome> outcome(boolean success,int result,boolean feedback,String key,
            calcite.wire.TranslatableText.Argument... args)throws IOException{
        return Optional.of(new WorldOutcome(success,result,reply(feedback,!success,key,args).orElseThrow()));
    }
    static Optional<WorldOutcome> outcomeAt(String command,int permission,boolean feedback,StockCommandPose source,
            PreparedCohortService.TicketedWorld world,boolean exactStore)throws IOException {
        if(permission<2||permission>4||source==null||world==null)return Optional.empty();
        var in=new StockCommandInput(command);
        if(!in.more())return Optional.empty();
        String verb=in.take();
        if(!List.of("setblock","fill","clone").contains(verb))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        var hooks=world.liveHooks(source.dimension());
        if(hooks.isEmpty())return outcome(false,0,true,"argument.pos.unloaded");
        var live=hooks.orElseThrow().world();
        try {
            if(verb.equals("setblock")) {
                var pos=in.position(source);
                int state=state(in.take());
                String mode=in.more()?in.take():"replace";
                if(in.more()||!List.of("replace","keep","strict").contains(mode))return Optional.empty();
                var old=live.state(pos);
                if(old.isEmpty())return outcome(false,0,true,"argument.pos.unloaded");
                if(mode.equals("keep")&&!air(old.getAsInt())||old.getAsInt()==state)
                    return outcome(false,0,true,"commands.setblock.failed");
                if(live.replace(pos,state,mode.equals("strict")?2:3).isEmpty())
                    return outcome(false,0,true,"commands.setblock.failed");
                return outcome(true,1,feedback,"commands.setblock.success",number(pos.x()),number(pos.y()),number(pos.z()));
            }
            var a=in.position(source);var b=in.position(source);
            long x=(long)Math.max(a.x(),b.x())-Math.min(a.x(),b.x())+1;
            long y=(long)Math.max(a.y(),b.y())-Math.min(a.y(),b.y())+1;
            long z=(long)Math.max(a.z(),b.z())-Math.min(a.z(),b.z())+1;
            long volume=x>LIMIT||y>LIMIT||z>LIMIT?Long.MAX_VALUE:x*y*z;
            if(volume>LIMIT)return outcome(false,0,true,"commands."+verb+".toobig",number(LIMIT),
                    new calcite.wire.TranslatableText.Number(new calcite.wire.NbtCodec.LongTag(volume)));
            if(verb.equals("clone"))return clone(in,source,live,a,b,feedback,exactStore);
            int state=state(in.take());
            String mode=in.more()?in.take():"replace";
            String filter=mode.equals("replace")&&in.more()?in.take():null;
            if(in.more()||!List.of("replace","keep","outline","hollow","strict").contains(mode))return Optional.empty();
            Integer filterType=filter==null?null:BLOCKS.blockTypeId(qualified(filter));
            if(filterType!=null&&filterType<0)return Optional.empty();
            var changes=new ArrayList<Change>();
            for(int dz=0;dz<z;dz++)for(int dy=0;dy<y;dy++)for(int dx=0;dx<x;dx++) {
                var pos=new BlockPos(Math.min(a.x(),b.x())+dx,Math.min(a.y(),b.y())+dy,Math.min(a.z(),b.z())+dz);
                var old=live.state(pos);
                if(old.isEmpty())return outcome(false,0,true,"argument.pos.unloaded");
                boolean edge=dx==0||dy==0||dz==0||dx==x-1||dy==y-1||dz==z-1;
                if(mode.equals("outline")&&!edge||mode.equals("keep")&&!air(old.getAsInt())
                        ||filterType!=null&&BLOCKS.blockType(old.getAsInt())!=filterType)continue;
                int next=mode.equals("hollow")&&!edge?state("minecraft:air"):state;
                if(old.getAsInt()!=next)changes.add(new Change(pos,next));
            }
            int count=apply(live,changes,mode.equals("strict")?2:3);
            return count==0?outcome(false,0,true,"commands.fill.failed"):outcome(true,count,feedback,"commands.fill.success",number(count));
        } catch(IllegalArgumentException invalid) {return Optional.empty();}
    }

    static Optional<Boolean> testBlock(StockCommandPose source,String coords,String block,PreparedCohortService.TicketedWorld world)throws IOException{
        int type=BLOCKS.blockTypeId(qualified(block));if(type<0)throw new IllegalArgumentException("unowned block predicate");
        var in=new StockCommandInput(coords);var pos=in.position(source);if(in.more())throw new IllegalArgumentException("coordinates");
        var hooks=world.liveHooks(source.dimension());if(hooks.isEmpty())return Optional.empty();
        var state=hooks.orElseThrow().world().state(pos);
        return state.isEmpty()?Optional.empty():Optional.of(BLOCKS.blockType(state.getAsInt())==type);
    }
    private record Change(BlockPos pos,int state) {}
    private static int apply(LivePlayWorld live,List<Change> changes,int flags)throws IOException {
        int count=0;
        for(var change:changes)if(live.replace(change.pos,change.state,flags).isPresent())count++;
        return count;
    }
    private static Optional<WorldOutcome> clone(StockCommandInput in,StockCommandPose source,
            LivePlayWorld live,BlockPos a,BlockPos b,boolean feedback,boolean exactStore)throws IOException {
        var dst=in.position(source);
        String mask=in.more()?in.take():"replace";
        String filter=mask.equals("filtered")?in.take():null;
        String mode=in.more()?in.take():"normal";
        if(in.more()||!List.of("replace","masked","filtered").contains(mask)
                ||!List.of("normal","force","strict").contains(mode))return Optional.empty();
        int filterType=filter==null?-1:BLOCKS.blockTypeId(qualified(filter));
        if(filter!=null&&filterType<0)return Optional.empty();
        int x0=Math.min(a.x(),b.x()),y0=Math.min(a.y(),b.y()),z0=Math.min(a.z(),b.z());
        int x1=Math.max(a.x(),b.x()),y1=Math.max(a.y(),b.y()),z1=Math.max(a.z(),b.z());
        long ex=(long)dst.x()+x1-x0,ey=(long)dst.y()+y1-y0,ez=(long)dst.z()+z1-z0;
        if(ex>Integer.MAX_VALUE||ey>Integer.MAX_VALUE||ez>Integer.MAX_VALUE)return outcome(false,0,true,"argument.pos.outofworld");
        if(!mode.equals("force")&&x0<=ex&&x1>=dst.x()&&y0<=ey&&y1>=dst.y()&&z0<=ez&&z1>=dst.z())
            return outcome(false,0,true,"commands.clone.overlap");
        // Native clone first installs barriers and copies source block ticks
        // and block entities. Existing direct stock clone lacks these owners.
        // A result callback may borrow only a proved changed, plain, tick-free
        // copy, where every accepted ordinary edit has the native count.
        if(exactStore&&!live.cloneSourceTicksAbsent(new BlockPos(x0,y0,z0),new BlockPos(x1,y1,z1)))return Optional.empty();
        int barrier=exactStore?state("minecraft:barrier"):-1;
        var changes=new ArrayList<Change>();
        for(int z=z0;;z++) {
            for(int y=y0;;y++) {
                for(int x=x0;;x++) {
                    var at=new BlockPos(x,y,z);var from=live.state(at);
                    var to=new BlockPos(dst.x()+x-x0,dst.y()+y-y0,dst.z()+z-z0);var old=live.state(to);
                    if(from.isEmpty()||old.isEmpty())return outcome(false,0,true,"argument.pos.unloaded");
                    int state=from.getAsInt();
                    if((!mask.equals("masked")||!air(state))&&(filterType<0||BLOCKS.blockType(state)==filterType)){
                        if(exactStore&&(state==barrier||state==old.getAsInt()||
                                calcite.world.BlockEntityStates.hasBlockEntity(state)||calcite.world.BlockEntityStates.hasBlockEntity(old.getAsInt())||
                                live.blockEntity(at).isPresent()||live.blockEntity(to).isPresent()))return Optional.empty();
                        changes.add(new Change(to,state));
                    }
                    if(x==x1)break;
                }
                if(y==y1)break;
            }
            if(z==z1)break;
        }
        int count=apply(live,changes,mode.equals("strict")?2:3);
        return count==0?outcome(false,0,true,"commands.clone.failed"):outcome(true,count,feedback,"commands.clone.success",number(count));
    }
    private static String qualified(String name){return name.indexOf(':')<0?"minecraft:"+name:name;}
    private static boolean air(int state) {
        String name=BLOCKS.blockName(BLOCKS.blockType(state));
        return name.equals("minecraft:air")||name.equals("minecraft:cave_air")||name.equals("minecraft:void_air");
    }
    private static int state(String value) {
        if(value.indexOf('{')>=0)throw new IllegalArgumentException("block entity data unavailable");
        int bracket=value.indexOf('[');
        String name=qualified(bracket<0?value:value.substring(0,bracket));
        if(!CommandBlockProperties.defined(name))throw new IllegalArgumentException("unknown block");
        var properties=new LinkedHashMap<String,calcite.wire.NbtCodec.Tag>();
        if(bracket>=0) {
            if(!value.endsWith("]"))throw new IllegalArgumentException("unclosed properties");
            String body=value.substring(bracket+1,value.length()-1);
            if(!body.isEmpty())for(String entry:body.split(",")) {
                var pair=entry.split("=",-1);
                if(pair.length!=2||!CommandBlockProperties.accepts(name,pair[0].trim(),pair[1].trim()))
                    throw new IllegalArgumentException("invalid property");
                properties.put(pair[0].trim(),new StringTag(pair[1].trim()));
            }
        }
        return BLOCKS.blockStates().decode(new CompoundTag(java.util.Map.of("id",new StringTag(name),
                "properties",new CompoundTag(properties))));
    }
}
