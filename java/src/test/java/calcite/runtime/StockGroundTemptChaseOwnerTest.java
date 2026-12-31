package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Source TemptGoal navigation for actual ordinary resident pig food/stick,
 * sheep and chicken chase. Reads previous flushed physical bodies; only the
 * source navigation state (not the production travel or RNG) is compared. */
public final class StockGroundTemptChaseOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1785,69),PLAYER=new UUID(1785,100);
    private static final Vec3 START=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static final String[] SPECIES={"pig","pig","sheep","chicken"};
    private static final String[] FOOD={"carrot","carrot_on_a_stick","wheat","wheat_seeds"};
    private static final float[] HEALTH={10,10,8,4};
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag body(Vec3 at,int mode){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+SPECIES[mode]));f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(at));
        f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Age",new IntTag(0));f.put("Health",new FloatTag(HEALTH[mode]));if(mode==3)f.put("EggLayTime",new IntTag(6000));
        f.put("PersistenceRequired",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static Vec3 readVec(Tag tag){
        var v=((ListTag)tag).elements();
        return new Vec3(((DoubleTag)v.get(0)).value(),((DoubleTag)v.get(1)).value(),((DoubleTag)v.get(2)).value());
    }
    private static void feed(LiveItemEntities owner,Vec3 at,int mode){
        var p=new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,at,at,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,100,p,mode==1||mode==3?-1:StockItemData.id("minecraft:"+FOOD[mode]),mode==1||mode==3?StockItemData.id("minecraft:"+FOOD[mode]):-1);
    }
    private static String bits(double v){return Long.toUnsignedString(Double.doubleToRawLongBits(v));}
    private static String triple(Vec3 p){return p==null?"-":bits(p.x())+","+bits(p.y())+","+bits(p.z());}
    private static String cell(BlockPos p){return p==null?"-":p.x()+","+p.y()+","+p.z();}
    private static String input(int mode,int t,long time,Vec3 p,boolean ground,int command,Vec3 target){
        return mode+" "+t+" "+time+" "+triple(p)+" "+ground+" "+command+" "+triple(target);
    }
    private static String result(StockGroundFollow.View v){
        return v.next()+" "+v.countdown()+" "+v.stuck()+" "+v.done()+" "+v.made()+" "+(v.id()==null?"-":v.id())+" "+cell(v.target())+" "
                +Integer.toUnsignedString(Float.floatToRawIntBits(v.waypoint()))+" "+Integer.toUnsignedString(Float.floatToRawIntBits(v.speed()))
                +" "+triple(v.wanted())+" "+(v.remaining().isEmpty()?"-":String.join(";",v.remaining().stream().map(StockGroundTemptChaseOwnerTest::cell).toList()));
    }
    private static void compare(String observed,Map<String,String> expected,boolean trace){
        if(trace){System.out.println(observed);return;}
        var s=observed.split(" ",3);eq(observed,expected.get(s[0]+"/"+s[1]),"actual native follow "+s[0]+"/"+s[1]);
    }
    private static Vec3 target(int mode,int t,Vec3 feet){
        if(mode==1)return new Vec3(14.5,64,8.5);
        if(t<=18)return new Vec3(14.5,64,8.5);
        if(t<=34)return new Vec3(10.5,64,13.5);
        if(t<=40)return new Vec3(feet.x()+2.2,64,feet.z());
        return new Vec3(Math.max(3.5,feet.x()-5),64,Math.min(13.5,feet.z()+1.5));
    }
    private static int actual(TicketedStockLevel level,LiveItemPhysics physics,Path root,int mode,
                              Map<String,String> expected,boolean trace)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(body(START,mode)),0,()->{});
        var ids=new AtomicInteger();var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        o.activate(COL);
        int count=0;int turns=62;
        var previous=disk.read(COL).entities();
        for(int t=1;t<=turns;t++){
            // This input is read from the *previous flushed entity Anvil*,
            // and checked against the actual resident's current projection.
            var p=readVec(previous.getFirst().children().get("Pos"));
            var live=o.mobViews().getFirst();eq(live.position(),p,"physical pre-turn body");
            boolean ground=((ByteTag)previous.getFirst().children().get("OnGround")).value()!=0;
            eq(live.ground(),ground,"physical pre-turn ground state");
            var target=target(mode,t,p);boolean full=t<=1||((t+live.entity())&1)==0;
            var delta=new Vec3(p.x()-target.x(),p.y()-target.y(),p.z()-target.z());
            double d=delta.x()*delta.x()+delta.y()*delta.y()+delta.z()*delta.z();
            if(d>100)throw new AssertionError("actual food player escaped ordinary range "+t+" "+p+" "+target);
            int command=!full?0:d<6.25?2:1;
            feed(o,target,mode);o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var view=o.nativeGroundFollow(ID);
            if(view==null)throw new AssertionError("actual path owner retired "+mode+"/"+t+" "+p+" "+target);
            compare(input(mode,t,t,p,ground,command,target)+" "+result(view),expected,trace);
            eq(o.nativeGroundEntityPath(ID),view.remaining(),"actual runtime consumed native remaining path");
            previous=new ItemEntityAnvil(root).read(COL).entities();
            eq(previous.getFirst().children().get("Pos"),vec(o.mobViews().getFirst().position()),"actual physical post-turn");
            count++;
        }
        o.unload(COL);o=new LiveItemEntities(physics,new ItemEntityAnvil(root),ids::incrementAndGet,UUID::randomUUID);o.activate(COL);
        eq(o.nativeGroundFollow(ID),null,"cold transient path state");
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"actual cold entity body");
        return count;
    }
    private static void refusal(TicketedStockLevel level,LiveItemPhysics physics,Path root,int mode,int kind)throws Exception{
        var doc=body(START,mode);
        if(kind==0){
            var fields=new LinkedHashMap<>(doc.children());
            fields.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:movement_speed"),"base",new DoubleTag(.15))))));
            doc=new CompoundTag(fields);
        }
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(doc),0,()->{});
        var o=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.activate(COL);
        var target=new Vec3(14.5,64,8.5);
        feed(o,target,mode);o.tick(List.of(COL),Map.of(COL,1L),1,2);
        if(kind==0){eq(o.nativeGroundFollow(ID),null,"unproved movement attribute");return;}
        var v=o.nativeGroundFollow(ID);
        if(v==null)throw new AssertionError("no native path before actual held edit");
        var at=v.remaining().getFirst();var terrain=level.editable(COL).orElseThrow().world();
        int cobweb=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:cobweb"));
        terrain.setBlock(at.x()&15,at.y(),at.z()&15,cobweb);
        feed(o,target,mode);o.tick(List.of(COL),Map.of(COL,1L),2,2);
        eq(o.nativeGroundFollow(ID),null,"changed source retires the private path receipt");
        terrain.setBlock(at.x()&15,at.y(),at.z()&15,0);
        feed(o,target,mode);o.tick(List.of(COL),Map.of(COL,1L),3,2);o.flush(3,()->{});
        eq(o.nativeGroundFollow(ID),null,"unproved elapsed path cannot be recreated");
        eq(new ItemEntityAnvil(root).read(COL).entities().size(),1,"physical body preserved");
    }
    private static final class NoEffects implements LiveFluidWorld.Effects{
        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
        public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
        public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
        public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
    }
    private static int run(Path root,int mode,Map<String,String> expected,boolean trace)throws Exception{
        var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
        if(mode==1){
            store.load(COL);var doc=store.read(COL).orElseThrow();
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates().size(),0);
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(int z=5;z<=11;z++)for(int y=64;y<=66;y++)palette.set(11,y&15,z,stone);
            store.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),VanillaWorldRegistries.v26_4_1().blockStates(),palette)));
        }
        try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
            level.settleBetweenTicks();
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
            var fluids=new LiveFluidWorld(play,shapes,new NoEffects(),new Random(1),1,2,false,true,true);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));
            var demands=Set.copyOf(level.fullDemand());
            int count=actual(level,physics,root.resolve("entities"),mode,expected,trace);
            if(!trace&&mode!=1){
                refusal(level,physics,root.resolve("attributes"),mode,0);
                refusal(level,physics,root.resolve("withdrawal"),mode,1);
            }
            eq(Set.copyOf(level.fullDemand()),demands,"native path following acquires no ticket");
            return count;
        }
    }
    public static void main(String...args)throws Exception{
        boolean trace=args.length>0&&args[0].equals("trace");var expected=new LinkedHashMap<String,String>();
        if(!trace)try(var in=Objects.requireNonNull(StockGroundTemptChaseOwnerTest.class.getResourceAsStream("stock-ground-tempt-chase-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var f=line.split(" ",3);expected.put(f[0]+"/"+f[1],line);
            }
        }
        int count=0;
        for(int mode=0;mode<=3;mode++){
            if(args.length>1&&mode!=Integer.parseInt(args[1]))continue;
            var root=Files.createTempDirectory("stock-ground-tempt-chase");
            try{count+=run(root,mode,expected,trace);}
            finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        }
        if(!trace){eq(count,expected.size(),"native follow rows");System.out.println("stock ground pig, sheep and chicken temptation chase: "+count+" native physical observations");}
    }
}
