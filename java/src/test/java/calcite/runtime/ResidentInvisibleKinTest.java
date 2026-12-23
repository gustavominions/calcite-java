package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.nio.file.*;
import java.util.*;

/** CAL-714 breed-invisible, native visibility range and dirty effects through actual resident owner. */
public final class ResidentInvisibleKinTest {
    private static final UUID SEEKER=new UUID(88,1),MATE=new UUID(88,2);
    private static final Vec3 ZERO=new Vec3(0,0,0),VIEWER=new Vec3(0,64,8);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public boolean mobDrops(){return false;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CompoundTag cow(UUID id,double x,int age,int love,boolean noAi,Active invis,int cover)throws Exception{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(64),new DoubleTag(8))));
        f.put("Age",new IntTag(age));f.put("InLove",new IntTag(love));f.put("NoAI",new ByteTag((byte)(noAi?1:0)));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));
        if(invis!=null)f.put("active_effects",new ListTag(10,List.of(invis.saved())));
        if(cover>0){
            String[] slots={"feet","legs","chest","head"},items={"iron_boots","iron_leggings","iron_chestplate","iron_helmet"};
            var gear=new LinkedHashMap<String,Tag>();
            for(int i=0;i<cover;i++)gear.put(slots[i],StockItemData.toSavedPlay(new ScalarItemStacks.Stack(StockItemData.id("minecraft:"+items[i]),1,List.of())));
            f.put("equipment",new CompoundTag(gear));
        }
        return new CompoundTag(f);
    }
    private static Active hiddenParticles(int duration){
        return new Active(Kind.INVISIBILITY,new Details(duration,0,false,false,true),List.of());
    }
    private record Scene(LiveItemEntities owner,ItemEntityAnvil store){}
    private static Scene scene(Path dir,List<CompoundTag> rows)throws Exception{
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,rows,0,()->{});
        var owner=new LiveItemEntities(new World(),store,new StockEntityIds(),UUID::randomUUID);owner.activate(COL);
        return new Scene(owner,store);
    }
    private static LiveResidentMobs.View view(Scene s,UUID id){return s.owner.mobViews().stream().filter(v->v.uuid().equals(id)).findFirst().orElseThrow();}
    private static Map<String,Tag> saved(Scene s,UUID id)throws Exception{
        return s.store.read(COL).entities().stream().filter(r->id.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static int duration(Scene s)throws Exception{
        return MobEffects.readAll(saved(s,MATE).get("active_effects")).stream().filter(e->e.kind()==Kind.INVISIBILITY).mapToInt(Active::duration).findFirst().orElse(0);
    }
    private static void ranges(Path root,boolean behaviorOnly)throws Exception{
        if(behaviorOnly){
            var s=scene(root,List.of(cow(SEEKER,1.5,0,600,false,null,0),cow(MATE,7.5,0,600,true,hiddenParticles(1200),0)));
            s.owner.tick(List.of(COL),1,2);eq(view(s,SEEKER).headYaw(),0F);return;
        }
        int n=0;
        for(int cover=0;cover<=4;cover++){
            double range=Math.max(2,8*(.7*(double)Math.max(.1F,cover/4F)));
            for(double delta:new double[]{-.001,0,.001}){
                double x=1.5+range+delta;
                var s=scene(root.resolve("range-"+n++),List.of(cow(SEEKER,1.5,0,600,false,null,0),
                        cow(MATE,x,0,600,true,hiddenParticles(1200),cover)));
                s.owner.tick(List.of(COL),1,2);
                double d=x-1.5;eq(s.owner.residentKinTarget(SEEKER,true),d*d<=range*range?MATE:null);
                eq((view(s,MATE).sharedFlags()&32)!=0,true);
                s.owner.flush(1,()->{});eq(duration(s),1199);
            }
        }
        var parent=scene(root.resolve("parent"),List.of(cow(SEEKER,1.5,-1000,0,false,null,0),cow(MATE,7.5,0,0,true,hiddenParticles(1200),0)));
        parent.owner.tick(List.of(COL),1,2);eq(parent.owner.residentKinTarget(SEEKER,false),MATE);
        System.out.println("15 actual armor-cover boundary searches; invisible adult still eligible as a parent");
    }
    private static final int META_ID=metaId();
    private static int metaId(){
        try{return new PacketReader(PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,List.of(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)0)))))).varInt();}
        catch(Exception e){throw new AssertionError(e);}
    }
    private static Map<Integer,PlayEntityMetadata.Value> metadata(List<byte[]> packets,int entity)throws Exception{
        var out=new LinkedHashMap<Integer,PlayEntityMetadata.Value>();
        for(var p:packets)if(new PacketReader(p).varInt()==META_ID){
            var update=PlayEntityMetadata.read(p);
            if(update.entity()==entity)for(var field:update.fields())out.put(field.slot(),field.value());
        }
        return out;
    }
    private static void sync(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception{
        // Mate's turn occurs first, but visibility remains its previously synced state until the world turn ends.
        var s=scene(root.resolve("expire"),List.of(cow(MATE,5.5,0,600,true,hiddenParticles(1),0),
                cow(SEEKER,1.5,0,600,false,null,0)));
        var tracker=new LiveResidentMobTracker(registry);int entity=view(s,MATE).entity();
        var before=metadata(tracker.refresh(s.owner,VIEWER,8,c->true),entity);
        eq(before.get(0),new PlayEntityMetadata.Tiny((byte)32));
        eq(before.get(11),new PlayEntityMetadata.Flag(true));eq(before.containsKey(10),false);
        s.owner.tick(List.of(COL),1,2);eq(s.owner.residentKinTarget(SEEKER,true),null);
        var changed=metadata(tracker.refresh(s.owner,VIEWER,8,c->true),entity);
        eq(changed.get(0),new PlayEntityMetadata.Tiny((byte)0));
        eq(changed.containsKey(11),false);
        s.owner.flush(1,()->{});eq(duration(s),0);eq(saved(s,MATE).containsKey("active_effects"),false);
        s.owner.tick(List.of(COL),2,2);eq(s.owner.residentKinTarget(SEEKER,true),MATE);
        var chain=new Active(Kind.INVISIBILITY,new Details(1,1,false,true,true),List.of(new Details(3,0,true,true,true)));
        var h=scene(root.resolve("chain"),List.of(cow(MATE,5.5,0,0,true,chain,0)));
        tracker=new LiveResidentMobTracker(registry);entity=view(h,MATE).entity();
        before=metadata(tracker.refresh(h.owner,VIEWER,8,c->true),entity);
        eq(before.get(10),new PlayEntityMetadata.EntityEffectParticles(OptionalInt.of(Kind.INVISIBILITY.particle(false).argb())));
        h.owner.tick(List.of(COL),1,2);h.owner.flush(1,()->{});eq(duration(h),2);
        var reopened=new LiveItemEntities(new World(),new ItemEntityAnvil(root.resolve("chain")),new StockEntityIds(),UUID::randomUUID);
        reopened.activate(COL);
        eq(reopened.mobViews().getFirst().sharedFlags(),(byte)32);
        changed=metadata(tracker.refresh(h.owner,VIEWER,8,c->true),entity);
        eq(changed.get(10),new PlayEntityMetadata.EntityEffectParticles(OptionalInt.of(Kind.INVISIBILITY.particle(true).argb())));
        eq(changed.get(11),new PlayEntityMetadata.Flag(true));eq(changed.containsKey(0),false);
        h.owner.tick(List.of(COL),2,2);eq(metadata(tracker.refresh(h.owner,VIEWER,8,c->true),entity).isEmpty(),true);
        h.owner.tick(List.of(COL),3,2);h.owner.flush(3,()->{});eq(duration(h),0);
        changed=metadata(tracker.refresh(h.owner,VIEWER,8,c->true),entity);
        eq(changed.get(0),new PlayEntityMetadata.Tiny((byte)0));
        eq(changed.get(10),new PlayEntityMetadata.EntityEffectParticles(OptionalInt.empty()));
        eq(changed.containsKey(11),false); // native no-effects branch leaves last ambience unchanged
        System.out.println("actual paired effect metadata: hidden particles, post-tick expiry, hidden-chain promotion, exact clear and saved reload");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-invisible-kin");
        try{
            ranges(root.resolve("ranges"),args.length>0);
            if(args.length==0){
                String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
                if(registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
                sync(root.resolve("sync"),PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
