package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual physical resident admission receipt; default tick stays behavior/order identical. */
public final class ResidentPhaseHandoffTest {
    private static final String EXPECTED="396db57396ed9022a2902cc1edda8ed2f93d297b19b706453add8d0a1cd5d978";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void yes(boolean b,String message){if(!b)throw new AssertionError(message);}
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        final List<String> moves=new ArrayList<>();
        public boolean available(ChunkPos pos){return pos.equals(A)||pos.equals(B);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){
            moves.add(p+" "+v);
            return new LiveItemEntities.Move(new Vec3(p.x()+v.x(),p.y(),p.z()+v.z()),new Vec3(v.x(),0,v.z()),true);
        }
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CompoundTag item(int id,int x){
        return new CompoundTag(Map.of(
                "id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(1,id)),
                "Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(64),new DoubleTag(5))),
                "Motion",new ListTag(6,List.of(new DoubleTag(.1),new DoubleTag(0),new DoubleTag(0))),
                "NoGravity",new ByteTag((byte)1),"OnGround",new ByteTag((byte)1),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:apple"),"count",new IntTag(1))),
                "Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)8)));
    }
    private static CompoundTag untouched(int id){return new CompoundTag(Map.of(
            "id",new StringTag("custom:untouched"),"UUID",LiveItemEntities.uuidTag(new UUID(2,id)),"payload",new IntTag(id)));}
    private static Map<ChunkPos,Long> listing(ChunkPos a,long ai,ChunkPos b,long bi){
        var out=new LinkedHashMap<ChunkPos,Long>();out.put(a,ai);out.put(b,bi);return out;
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var out=new TreeMap<String,Tag>();c.children().forEach((k,v)->out.put(k,canonical(v)));return new CompoundTag(out);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(ResidentPhaseHandoffTest::canonical).toList());
        return tag;
    }
    private static void add(MessageDigest sha,Object text){sha.update((text+"\n").getBytes(StandardCharsets.UTF_8));}
    private static void unavailable(Runnable action){
        try{action.run();throw new AssertionError("stale or foreign cut was accepted");}
        catch(IllegalStateException expected){}
    }
    private static void tick(LiveItemEntities owner,Level world,List<ChunkPos> active,Map<ChunkPos,Long> listed,int time,boolean handoff)throws Exception{
        if(!handoff){owner.tick(active,listed,time,2);return;}
        int before=world.moves.size();
        var cut=owner.prepareResidents(active,listed);
        eq(world.moves.size(),before);
        // Actual saved bodies are available before a resident turn.
        for(var pos:active)yes(owner.loadedColumns().contains(pos),"missing admitted body "+pos);
        unavailable(()->{try{owner.prepareResidents(active,listed);}catch(java.io.IOException e){throw new AssertionError(e);}});
        try(var other=Executors.newSingleThreadExecutor()){
            yes(other.submit(()->{
                try{owner.tickPrepared(cut,active,listed,time,2);return false;}
                catch(IllegalStateException expected){return true;}
            }).get(),"worker admitted the owner turn");
        }
        yes(owner.tickPrepared(cut,active,listed,time,2),"current cut refused");
        unavailable(()->{try{owner.tickPrepared(cut,active,listed,time,2);}catch(java.io.IOException e){throw new AssertionError(e);}});
    }
    private static String run(Path root,boolean handoff)throws Exception{
        var store=new ItemEntityAnvil(root);
        store.initializeIfAbsent(A,List.of(item(1,3),untouched(1)),0,()->{});
        store.initializeIfAbsent(B,List.of(item(2,19),untouched(2)),0,()->{});
        var ids=new AtomicInteger();var world=new Level();
        var owner=new LiveItemEntities(world,store,ids::incrementAndGet,()->new UUID(3,ids.get()));
        var sha=MessageDigest.getInstance("SHA-256");
        var first=listing(A,10,B,20);
        tick(owner,world,List.of(A),first,1,handoff);
        eq(ids.get(),1);add(sha,owner.views());
        var second=listing(B,21,A,10);
        tick(owner,world,List.of(B,A),second,2,handoff);
        eq(ids.get(),2);add(sha,owner.views());
        // A listing order change with the same key/value set is a stale cut,
        // as is a ticking membership change. Prepare again from the real receipt.
        var third=listing(A,10,B,21);
        if(handoff){
            int before=world.moves.size();
            var stale=owner.prepareResidents(List.of(A,B),second);
            yes(!owner.tickPrepared(stale,List.of(A,B),third,3,2),"stale listing order ran");
            eq(world.moves.size(),before);
            var changed=listing(A,11,B,21);
            var withdrawn=owner.prepareResidents(List.of(A,B),changed);
            yes(!owner.tickPrepared(withdrawn,List.of(B),third,3,2),"withdrawn body/relisting turn ran");
            eq(world.moves.size(),before);
        }
        tick(owner,world,List.of(B),third,3,handoff);
        add(sha,owner.views());
        owner.tick(List.of(A),4,2); // the original unlisted API still works.
        add(sha,owner.views());add(sha,world.moves);add(sha,ids.get());
        owner.flush(4,()->{});
        var reopened=new ItemEntityAnvil(root);
        for(var at:List.of(A,B)){
            var rows=reopened.read(at).entities();
            eq(rows.size(),2);
            yes(rows.stream().anyMatch(r->r.children().get("id").equals(new StringTag("custom:untouched"))),"lost untouched row");
            for(var row:rows)sha.update(NbtCodec.writeNamed(new Named("",canonical(row))));
        }
        return HexFormat.of().formatHex(sha.digest());
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-phase-handoff");
        try{
            String direct=run(Files.createDirectory(root.resolve("direct")),false);
            if(args.length==1&&args[0].equals("--direct")){System.out.println(direct);return;}
            String prepared=run(Files.createDirectory(root.resolve("prepared")),true);
            eq(prepared,direct);eq(direct,EXPECTED);
            System.out.println("Resident entity admission/turn cut: same ordered movement, IDs, listing receipt and saved NBT "+prepared);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
