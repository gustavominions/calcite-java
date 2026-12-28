package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.SignalQueries;
import calcite.wire.NbtCodec.*;
import calcite.world.LiveChunkEditor;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/** Piston structure resolution and moving block entities for the live level. */
final class LivePistons {
    private static final Direction[] DIRECTIONS={Direction.DOWN,Direction.UP,Direction.NORTH,
            Direction.SOUTH,Direction.WEST,Direction.EAST};
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final SignalQueries signals;
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    private final int air;
    interface BodyPush { void push(BlockPos source, ResidentPistonShape piston, long now); }
    private BodyPush bodyPush=(p,m,t)->{};
    void bodyPush(BodyPush push){bodyPush=Objects.requireNonNull(push);}
    LivePistons(LivePlayWorld world,LiveBlockUpdates blocks,SignalQueries signals) {
        this.world=world;this.blocks=blocks;this.signals=signals;
        air=registry.blockStates().decode(new StringTag("minecraft:air"));
    }
    private boolean is(int s,String name) { return blocks.name(s).equals("minecraft:"+name); }
    boolean base(int s) { return is(s,"piston")||is(s,"sticky_piston"); }
    boolean head(int s) { return is(s,"piston_head"); }
    boolean moving(int s) { return is(s,"moving_piston"); }
    private boolean sticky(int s) { return is(s,"slime_block")||is(s,"honey_block"); }
    private boolean sticks(int a,int b) {
        return !(is(a,"slime_block")&&is(b,"honey_block")||is(a,"honey_block")&&is(b,"slime_block"))
                && (sticky(a)||sticky(b));
    }
    private boolean flag(int s,String key) { return "true".equals(blocks.prop(s,key)); }
    private int read(BlockPos p) { return blocks.read(p); }
    private boolean powered(BlockPos p,Direction facing) {
        for(var d:DIRECTIONS)if(d!=facing && signals.signal(d.move(p),d,true)>0)return true;
        var above=Direction.UP.move(p);
        for(var d:DIRECTIONS)if(d!=Direction.DOWN && signals.signal(d.move(above),d,true)>0)return true;
        return false;
    }
    void check(BlockPos p,int s) {
        var d=blocks.facing(s); if(d==null)return;
        boolean on=powered(p,d);
        if(on==flag(s,"extended"))return;
        if(on && resolve(p,d,true,false)==null)return;
        world.scheduleBlock(blocks.blockKind(s),p,1,0);
    }
    private boolean movable(int s,Direction push,boolean destroy,Direction approach) {
        if(is(s,"air")||is(s,"cave_air")||is(s,"void_air"))return true;
        if(base(s))return !flag(s,"extended");
        int reaction=LivePistonFacts.reaction(s);
        if(reaction==3||reaction==1&&push!=approach||reaction==2&&!destroy)return false;
        return !LiveChunkEditor.hasBlockEntity(s);
    }
    private final class Plan {
        final BlockPos base,emptyHead;
        final Direction push;
        final LinkedHashMap<BlockPos,Integer> moving=new LinkedHashMap<>(),broken=new LinkedHashMap<>();
        Plan(BlockPos base,Direction push,BlockPos emptyHead) { this.base=base;this.push=push;this.emptyHead=emptyHead; }
        int at(BlockPos p) { return p.equals(emptyHead)?air:read(p); }
        boolean line(BlockPos start,Direction approach) {
            int s=at(start);
            if(air(s)||!movable(s,push,false,approach)||start.equals(base)||moving.containsKey(start))return true;
            var back=new ArrayList<BlockPos>(); back.add(start);
            BlockPos current=start; int currentState=s;
            while(sticky(currentState)) {
                var prev=push.opposite().move(current); int ps=at(prev);
                if(air(ps)||prev.equals(base)||moving.containsKey(prev)||!sticks(currentState,ps)
                        ||!movable(ps,push,false,push.opposite()))break;
                back.add(prev);current=prev;currentState=ps;
            }
            if(moving.size()+back.size()>12)return false;
            for(int i=back.size()-1;i>=0;i--) {var p=back.get(i);moving.putIfAbsent(p,at(p));}
            var next=push.move(start);
            while(!moving.containsKey(next)) {
                int n=at(next);
                if(air(n))break;
                if(next.equals(base)||!movable(n,push,true,push))return false;
                if(LivePistonFacts.reaction(n)==2) {broken.put(next,n);break;}
                if(moving.size()>=12)return false;
                moving.put(next,n);next=push.move(next);
            }
            return true;
        }
    }
    private boolean air(int s) { return is(s,"air")||is(s,"cave_air")||is(s,"void_air"); }
    private Plan resolve(BlockPos p,Direction d,boolean extending,boolean removeHead) {
        Direction push=extending?d:d.opposite();
        var head=d.move(p);var start=extending?head:d.move(head);
        var plan=new Plan(p,push,removeHead?head:null);
        if(world.state(start).isEmpty())return null;
        int first=plan.at(start);
        if(!movable(first,push,false,d)) {
            if(extending&&LivePistonFacts.reaction(first)==2) {plan.broken.put(start,first);return plan;}
            return null;
        }
        if(!plan.line(start,d))return null;
        // New branches may append more sticky blocks while we visit the list.
        var visited=new HashSet<BlockPos>();
        while(true) {
            var next=plan.moving.entrySet().stream().filter(e->sticky(e.getValue())&&!visited.contains(e.getKey()))
                    .findFirst();
            if(next.isEmpty())break;
            var entry=next.get();var at=entry.getKey();visited.add(at);
            for(var side:DIRECTIONS)if(side!=push&&side!=push.opposite()) {
                var other=side.move(at);
                if(sticks(entry.getValue(),plan.at(other))&&!plan.line(other,side))return null;
            }
        }
        return plan;
    }
    private int typed(String name,Direction d,boolean sticky) {
        int state=registry.blockStates().decode(new StringTag("minecraft:"+name));
        state=blocks.with(state,"facing",d.name().toLowerCase(Locale.ROOT));
        return blocks.with(state,"type",sticky?"sticky":"normal");
    }
    private CompoundTag stateTag(int state) {
        String text=registry.commandText(state);int bracket=text.indexOf('[');
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Name",new StringTag(bracket<0?text:text.substring(0,bracket)));
        if(bracket>=0) {
            var props=new LinkedHashMap<String,Tag>();
            for(String pair:text.substring(bracket+1,text.length()-1).split(",")) {
                int split=pair.indexOf('=');if(split>0)props.put(pair.substring(0,split),new StringTag(pair.substring(split+1)));
            }
            fields.put("Properties",new CompoundTag(props));
        }
        return new CompoundTag(fields);
    }
    private int decodeState(CompoundTag state) {
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",state.children().get("Name"));
        if(state.children().containsKey("Properties"))fields.put("properties",state.children().get("Properties"));
        return registry.blockStates().decode(new CompoundTag(fields));
    }
    private boolean startMoving(BlockPos p,Direction d,int moved,boolean extending,boolean source,boolean sticky,boolean observe) throws IOException {
        int moving=typed("moving_piston",d,sticky);
        var entity=new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),"x",new IntTag(p.x()),
                "y",new IntTag(p.y()),"z",new IntTag(p.z()),"blockState",stateTag(moved),
                "facing",new IntTag(Arrays.asList(DIRECTIONS).indexOf(d)),"progress",new FloatTag(0),
                "extending",new ByteTag((byte)(extending?1:0)),"source",new ByteTag((byte)(source?1:0))));
        if(world.replaceMoving(p,moving,entity,2).isEmpty())return false;
        world.scheduleBlock(blocks.blockKind(moving),p,1,0);
        return !observe||world.blockEntity(p).filter(entity::equals).isPresent();
    }
    private boolean available(BlockPos p) {
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
            if(world.state(p.offset(x*16,0,z*16)).isEmpty())return false;
        return true;
    }
    private boolean available(Plan plan,BlockPos p,Direction d) {
        if(!available(p)||!available(d.move(p)))return false;
        for(var at:plan.moving.keySet())if(!available(at)||!available(plan.push.move(at)))return false;
        for(var at:plan.broken.keySet())if(!available(at))return false;
        return true;
    }
    /** Actual writes, not all proposed writes; row order follows the native reversed push lists. */
    private static final class Receipt {
        final BlockPos base;final boolean extending;
        List<BlockPos> moved=List.of(),destinations=List.of(),destroyed=List.of();
        List<Integer> states=List.of();
        Receipt(BlockPos p,boolean ext){base=p;extending=ext;}
        LivePlayWorld.PistonReceipt freeze(){return new LivePlayWorld.PistonReceipt(base,extending,moved,destinations,states,destroyed);}
    }
    private void move(Plan plan,BlockPos p,Direction d,boolean extend,boolean sticky,Receipt result) throws IOException {
        Set<BlockPos> removed=result==null?null:new HashSet<>();
        Set<BlockPos> installed=result==null?null:new HashSet<>();
        for(var at:plan.broken.keySet())
            if(world.replace(at,air,2).isPresent()&&removed!=null)removed.add(at);
        var order=new ArrayList<>(plan.moving.entrySet());
        // Every destination is one step along the same axis, so process the leading blocks first.
        order.sort(Comparator.comparingInt((Map.Entry<BlockPos,Integer> e)->projection(e.getKey(),plan.push)).reversed());
        var destinations=new HashSet<BlockPos>();
        for(var e:order) {
            var to=plan.push.move(e.getKey());destinations.add(to);
            if(startMoving(to,d,e.getValue(),extend,false,false,installed!=null)&&installed!=null)installed.add(e.getKey());
        }
        var head=d.move(p);
        if(extend) {
            destinations.add(head);startMoving(head,d,typed("piston_head",d,sticky),true,true,sticky,false);
        }
        for(var at:plan.moving.keySet())if(!destinations.contains(at))world.replace(at,air,2);
        for(var at:plan.broken.keySet())blocks.pistonNotify(at);
        for(var at:plan.moving.keySet())blocks.pistonNotify(at);
        if(result!=null){
            var writes=new ArrayList<BlockPos>(installed.size());
            var tos=new ArrayList<BlockPos>(installed.size());
            var states=new ArrayList<Integer>(installed.size());
            var destroyed=new ArrayList<BlockPos>(removed.size());
            for(var row : new ArrayList<>(plan.moving.entrySet()).reversed())if(installed.contains(row.getKey())){
                writes.add(row.getKey());tos.add(plan.push.move(row.getKey()));states.add(row.getValue());
            }
            for(var at:new ArrayList<>(plan.broken.keySet()).reversed())if(removed.contains(at))destroyed.add(at);
            result.moved=writes;result.destinations=tos;result.states=states;result.destroyed=destroyed;
        }
    }
    private LivePlayWorld.PistonPlan snapshot(Plan moves,BlockPos p,Direction d,boolean extending) {
        var affected=new LinkedHashSet<BlockPos>();
        affected.add(p);affected.add(d.move(p));
        if(moves!=null){
            for(var from:moves.moving.keySet()){affected.add(from);affected.add(moves.push.move(from));}
            affected.addAll(moves.broken.keySet());
        }
        return new LivePlayWorld.PistonPlan(p,extending,moves==null?List.of():List.copyOf(moves.moving.keySet()),
                moves==null?List.of():List.copyOf(moves.broken.keySet()),List.copyOf(affected));
    }

    private int projection(BlockPos p,Direction d) {
        return switch(d) {case EAST->p.x();case WEST->-p.x();case UP->p.y();case DOWN->-p.y();
            case SOUTH->p.z();case NORTH->-p.z();};
    }
    void act(BlockPos p,int s) {
        Direction d=blocks.facing(s);if(d==null)return;
        boolean on=powered(p,d),out=flag(s,"extended"),sticky=is(s,"sticky_piston");
        if(on==out)return;
        try {
            if(on) {
                var plan=resolve(p,d,true,false);if(plan==null||!available(plan,p,d))return;
                if(world.listensForPistons()){
                    var ask=snapshot(plan,p,d,true);
                    if(world.cancelPiston(ask)||read(p)!=s||!powered(p,d))return;
                    // A handler can edit the level; never push beyond its inspected positions.
                    plan=resolve(p,d,true,false);
                    if(plan==null||!available(plan,p,d)||!ask.affected().containsAll(snapshot(plan,p,d,true).affected()))return;
                }
                Receipt receipt=world.observesPistons()?new Receipt(p,true):null;
                move(plan,p,d,true,sticky,receipt);
                world.replace(p,blocks.with(s,"extended","true"),3);
                if(receipt!=null)world.pistonCommitted(receipt.freeze());
            } else {
                var head=d.move(p);
                if(!available(p)||!available(head))return;
                LivePlayWorld.PistonPlan ask=null;
                if(world.listensForPistons()){
                    var planned=sticky?resolve(p,d,false,true):null;
                    ask=snapshot(planned,p,d,false);
                    if(world.cancelPiston(ask)||read(p)!=s||powered(p,d))return;
                }
                if(moving(read(head)))finish(head);
                int base=blocks.with(s,"extended","false");
                Receipt receipt=world.observesPistons()?new Receipt(p,false):null;
                startMoving(p,d,base,false,true,sticky,false);
                Plan plan=sticky?resolve(p,d,false,true):null;
                if(plan!=null&&available(plan,p,d)&&!plan.moving.isEmpty()&&
                        (ask==null||ask.affected().containsAll(snapshot(plan,p,d,false).affected())))move(plan,p,d,false,true,receipt);
                else if(head(read(head)))world.replace(head,air,3);
                blocks.pistonNotify(p);
                if(receipt!=null)world.pistonCommitted(receipt.freeze());
            }
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    void tickMoving(BlockPos p,int s) {
        var entity=world.blockEntity(p);if(entity.isEmpty())return;
        var progress=entity.get().children().get("progress");
        float value=progress instanceof FloatTag f?f.value():0;
        try {
            if(value>=1) {finish(p);return;}
            var moving=ResidentPistonShape.read(entity.get());
            if(moving!=null)bodyPush.push(p,moving,world.gameTime());
            world.blockEntityField(p,"progress",new FloatTag(Math.min(1,value+.5F)));
            world.scheduleBlock(blocks.blockKind(s),p,1,0);
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    void resume(CompoundTag entity) {
        var f=entity.children();
        if(!new StringTag("minecraft:piston").equals(f.get("id")) || !(f.get("x") instanceof IntTag x)
                || !(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return;
        var p=new BlockPos(x.value(),y.value(),z.value());var s=world.state(p);
        if(s.isPresent()&&moving(s.getAsInt()))world.scheduleBlock(blocks.blockKind(s.getAsInt()),p,1,0);
    }
    private void finish(BlockPos p) throws IOException {
        var entity=world.blockEntity(p);if(entity.isEmpty())return;
        if(!(entity.get().children().get("blockState") instanceof CompoundTag state))return;
        int moved=decodeState(state);
        if("true".equals(blocks.prop(moved,"waterlogged")))moved=blocks.with(moved,"waterlogged","false");
        world.replaceMoving(p,moved,null,3);
    }
    void headChanged(BlockPos p,int s) {
        var d=blocks.facing(s);if(d==null)return;
        int base=read(d.opposite().move(p));
        if(!(base(base)&&flag(base,"extended")&&blocks.facing(base)==d) && !moving(base)) {
            try {world.replace(p,air,3);}catch(IOException failure){throw new UncheckedIOException(failure);}
        }
    }
}
