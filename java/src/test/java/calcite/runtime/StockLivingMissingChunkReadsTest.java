package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-3242: existing selected stock adult farm travel approaches missing
 * chunk edges. The body's center remains under its actual admitted owner. */
public final class StockLivingMissingChunkReadsTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3242,81);
    private static final double[][] MOVES={
        {13.4,8.5,.6,0,0},{2.6,8.5,-.6,0,1},{13.4,13.4,.6,.6,1},
        {2.6,2.6,-.6,-.6,0},{13.4,2.6,.6,-.6,1},{2.6,13.4,-.6,.6,0}
    };
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(String species,double[] move){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(new Vec3(move[0],80,move[1])));
        f.put("Motion",vec(new Vec3(move[2],-.05,move[3])));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)0));f.put("Health",new FloatTag(species.equals("sheep")?8:10));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(move[4]!=0)f.put("NoGravity",new ByteTag((byte)1));
        if(species.equals("sheep")){f.put("Color",new ByteTag((byte)5));f.put("Sheared",new ByteTag((byte)1));}
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
            boolean selected,List<ResidentIdleAmbient.Sound> sounds)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var shapes=MovementShapeCatalog.builtin();
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected)o.bindNativeSavedConstructorReservations(new StockConstructorReservations(seeds,0));
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        o.activate(C);return o;
    }
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(float f){return Integer.toUnsignedString(Float.floatToRawIntBits(f));}
    private static String bits(Vec3 p){return bits(p.x())+"\t"+bits(p.y())+"\t"+bits(p.z());}
    private static String snapshot(TicketedStockLevel level){
        var slots=level.residentReadHeldSlots();
        var raw=new ArrayList<String>();
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Long.toString(slots.get(i).key()):"8053347149716602");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Byte.toString(slots.get(i).status()):"-1");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Integer.toString(slots.get(i).held()):"0");
        var described=new ArrayList<String>();
        for(int i=0;i<4;i++){
            if(i>=slots.size()){described.add("none");continue;}
            var r=slots.get(i);var at=ChunkPos.unpack(r.key());
            described.add(at.x()+":"+at.z()+":"+r.status());
        }
        var pending=level.pendingResidentReadRows().stream().map(row->{
            var at=ChunkPos.unpack(row.key());return at.x()+":"+at.z()+"@"+row.level();
        }).toList();
        return "["+String.join(", ",raw)+"]\t"+"slots=["+String.join(",",described)+"] pending=["+String.join(",",pending)+"]";
    }
    private static StockPigStroll.State stroll(LiveItemEntities o,String species){
        if(!species.equals("sheep"))return o.nativeFarmStroll(ID);
        var s=o.nativeSheepTravel(ID);return s==null?null:s.stroll();
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-living-missing-chunk-reads");
        boolean emit=args.length>0&&args[0].equals("--emit");
        List<String> expected;
        if(emit)expected=List.of();
        else try(var in=Objects.requireNonNull(StockLivingMissingChunkReadsTest.class.getResourceAsStream("stock-living-missing-chunk-reads-source.tsv"))){
            expected=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        }
        int total=0,issued=0,coldReopens=0;
        try{
            for(boolean selected:new boolean[]{true,false}){
                int line=0;
                for(String species:List.of("cow","pig","mooshroom","sheep"))for(int i=0;i<MOVES.length;i++){
                    var dir=root.resolve(species+"-"+i+"-"+selected);var disk=new ItemEntityAnvil(dir);
                    disk.initializeIfAbsent(C,List.of(row(species,MOVES[i])),0,()->{});
                    var ids=new AtomicInteger(1360);var seeds=new RegionCounters.Seeds(1785L,0);
                    var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
                    CompoundTag saved;
                    try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(C)){
                        StockLocalBlockCommandOwnerTest.load(level,C);
                        var o=owner(level,disk,ids,seeds,selected,sounds);
                        check(stroll(o,species)!=null,"existing source not selected "+species+"/"+i);
                        for(int t=1;t<=5;t++){
                            sounds.clear();o.tick(List.of(C),Map.of(C,1L),t,2);o.flush(t,()->{});
                            var body=o.mobViews().getFirst();var state=stroll(o,species);
                            check(state!=null,"lost previously selected body "+species+"/"+i+"/"+t+"/"+selected);
                            check(o.bodyRandomState(ID).orElseThrow().equals(state.voice().random()),"actual native body RNG publication");
                            saved=new ItemEntityAnvil(dir).read(C).entities().getFirst();var f=saved.children();
                            check(f.get("Pos").equals(vec(body.position()))&&f.get("Motion").equals(vec(body.velocity())),"physical body");
                            check(!body.ground()&&C.equals(ChunkPos.containing(body.position().x(),body.position().z())),"existing held center");
                            String actual=species+"\t"+i+"\t"+t+"\t"+bits(body.position())+"\t"+bits(body.velocity())+"\t"+
                                    bits(((DoubleTag)f.get("fall_distance")).value())+"\t"+state.voice().random().seed()+"\t"+o.residentIdleTicks(ID)+"\t"+
                                    bits(body.yaw())+"\t"+bits(body.pitch())+"\t"+bits(body.headYaw())+"\t"+state.nav().view().next()+"\t"+
                                    state.nav().view().made()+"\t"+sounds.size()+"\t"+snapshot(level);
                            if(emit){if(selected)System.out.println(actual);}
                            else check(actual.equals(expected.get(line)),species+"/"+i+"/"+t+"/"+selected+"\n"+actual+"\n"+expected.get(line));
                            line++;total++;
                        }
                        saved=new ItemEntityAnvil(dir).read(C).entities().getFirst();
                        var pending=level.pendingResidentReadRows();var loading=level.residentReadHeldSlots().stream()
                                .filter(slot->slot.held()==2).map(slot->ChunkPos.unpack(slot.key())).distinct().toList();
                        check(!loading.isEmpty(),"no actual missing body requester "+species+"/"+i);
                        for(var at:loading)check(!level.fullResident(at)&&!level.navigationChunkNow(at),"eager holder admission");
                        issued+=loading.size();
                        hold.close();level.settleBetweenTicks();
                        for(var row:pending){
                            var at=ChunkPos.unpack(row.key());
                            check(level.hasReadTicket(at,33),"missing actual UNKNOWN");
                            StockLocalBlockCommandOwnerTest.load(level,at);
                        }
                        for(var at:loading)check(level.navigationChunkNow(at),"loading did not observe real FULL");
                        level.ageTickets(true);level.ageTickets(true);
                        for(var row:pending)check(!level.hasReadTicket(ChunkPos.unpack(row.key()),33),"UNKNOWN did not expire");
                    }
                    try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(C)){
                        StockLocalBlockCommandOwnerTest.load(level,C);
                        var reopened=owner(level,new ItemEntityAnvil(dir),ids,seeds,selected,new ArrayList<>());
                        var body=reopened.mobViews().getFirst();var f=saved.children();
                        check(vec(body.position()).equals(f.get("Pos"))&&vec(body.velocity()).equals(f.get("Motion")),"actual cold pose");
                        check(new ItemEntityAnvil(dir).read(C).entities().equals(List.of(saved)),"unchanged physical cold entity");
                        check(level.pendingResidentReadRows().isEmpty(),"cold cache created a source ticket");
                        coldReopens++;
                    }
                }
                if(!emit)check(line==expected.size(),"native rows total");
            }
            // Already-admitted adult whose actual request leaves the held
            // center is still not an authorized remote body/ticket source.
            var refusal=root.resolve("cross-unheld");var disk=new ItemEntityAnvil(refusal);
            disk.initializeIfAbsent(C,List.of(row("cow",new double[]{13.4,8.5,3,0,1})),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(C)){
                StockLocalBlockCommandOwnerTest.load(level,C);
                var o=owner(level,disk,new AtomicInteger(1360),new RegionCounters.Seeds(1785L,0),true,new ArrayList<>());
                check(stroll(o,"cow")!=null,"actual admitted control");
                o.tick(List.of(C),Map.of(C,1L),1,2);o.flush(1,()->{});
                check(stroll(o,"cow")==null&&level.pendingResidentReadRows().isEmpty(),"unheld destination acquired authority");
                check(disk.read(C).entities().size()==1,"actual control body retained");
            }
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(!emit)System.out.println(total+" actual native farm/held-edge body and RNG frames, "+issued+" real missing ordered UNKNOWN receipts, "+coldReopens+" cold reopens, cross-holder refusal");
    }
}
