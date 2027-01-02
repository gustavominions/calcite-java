package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.PlayJoinPackets.GameMode;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

import static calcite.runtime.StockInsideReadOrderTest.check;

/** Native constructor/status cursor at real acknowledged placement,
 * physical player saves, existing stock mending and actual new-body draws. */
public final class StockPlayerRandomOwnerTest {
    static final UUID ACTOR=new UUID(3001,1);
    static final String DIM="minecraft:overworld";
    static Stack tool(){
        int mending=StockEnchantmentRegistry.builtin().index("minecraft:mending");
        return new Stack(StockItemData.id("minecraft:diamond_sword"),1,List.of(
                new Change(Component.DAMAGE,new NumberValue(100)),new Change(Component.ENCHANTMENTS,new EnchantmentValue(mending,1))));
    }
    static int damage(Stack s){return ((NumberValue)calcite.wire.ScalarItemStacks.builtin().effective(s,Component.DAMAGE)).value();}
    static CompoundTag saved(int kind){
        if(kind==0)return null;
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Pos",StockPlayerAirTravelTest.vec(8.5,64,8.5));
        fields.put("Dimension",new StringTag(DIM));
        if(kind==2)fields.put("XpSeed",new IntTag(77));
        return new CompoundTag(fields);
    }
    static PlayerPlacement.Join place(CompoundTag data,RegionCounters.Seeds seeds,StockEntityIds ids,long now)throws Exception{
        var level=new PlayerPlacementTest.Fixture();level.full=level.entities=level.safe=true;
        var placement=PlayerPlacement.begin(ACTOR,new PlayerPlacement.Settings(GameMode.SURVIVAL,false,0),level,
                who->{check(who.equals(ACTOR),"actual placement source");return data;},()->17L,seeds);
        check(placement.tick()==PlayerPlacement.State.READY,"actual Ready.spawn cut");
        var joined=placement.commit(ids,OptionalInt.empty(),now);
        check(placement.committed(joined)&&joined.constructorRandom()!=null,"actual constructor receipt");
        return joined;
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerRandomOwnerTest.class.getResourceAsStream("stock-player-random-owner-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path root=Files.createTempDirectory("stock-player-random");var files=new PlayerSaveFiles(root,Clock.systemUTC());
        int rows=0;
        try{
            for(int scene=0;scene<8;scene++){
                var seeds=new RegionCounters.Seeds(scene<4?null:(long)scene*-1729,0);
                var ids=new StockEntityIds();for(int i=0;i<scene*64;i++)ids.getAsInt();
                long now=scene*12345L+19;
                var constructors=new StockConstructorReservations(seeds,now);
                for(int kind=0;kind<3;kind++){
                    var data=saved(kind);
                    int id=ids.previewNextStockTrial().orElseThrow();
                    var expected=StockPlayerRandom.construct(RegionCounters.Seeds.fromState(seeds.snapshot()).take(id,now));
                    var joined=place(data,seeds,ids,now);
                    check(joined.entityId()==id&&joined.constructorRandom().equals(expected.state()),"actual saved placement draw");
                    var random=new StockPlayerRandom(joined.constructorRandom());long initial=random.snapshot().seed();
                    var vitals=new StockPlayVitals(joined.savedData());vitals.initializeSavedXpSeed(joined.savedData(),random);
                    int xpSeed=vitals.status().xpSeed();long loaded=random.snapshot().seed();
                    var inv=new StockPlayInventoryOwner(null,0,()->true);
                    inv.inventory().setMenuSlot(36,tool());inv.inventory().setWorn(PlayerInventory.Equipment.OFFHAND,tool());
                    var repair=inv.repairExperience(1,random);
                    check(repair.changed()&&repair.remaining()==0,"actual selected mending item");
                    int pick=damage(inv.held())==98?0:1;
                    check(pick==0?damage(inv.inventory().worn(PlayerInventory.Equipment.OFFHAND))==100:
                            damage(inv.held())==100&&damage(inv.inventory().worn(PlayerInventory.Equipment.OFFHAND))==98,"one actual repaired item");
                    var beforeTrial=random.snapshot();
                    try(var refused=random.lendBody()){
                        refused.nextLong();
                        try{random.nextInt();throw new AssertionError("player read while body's cursor lent");}catch(IllegalStateException expectedFailure){}
                    }
                    check(beforeTrial.equals(random.snapshot()),"aborted body candidate discards its private trial cursor");
                    int one;
                    try(var body=random.lendBody()){
                        one=body.nextInt(1);body.bodyBack();
                    }
                    long afterChoice=random.snapshot().seed();
                    int next=random.nextInt();long after=random.snapshot().seed();
                    // Same real constructor drawer, actual extra allocation
                    // for respawn; the old public entity ID is untouched.
                    constructors.handed(now+1);int made=ids.getAsInt();
                    long respawnSeed=constructors.selected(constructors.reserve(made),made).orElseThrow();
                    var respawn=StockPlayerRandom.construct(respawnSeed);
                    random.unproved();check(!random.precise()&&random.available(),"legacy approximate action cannot certify a body");
                    random.replace(respawn.state());check(random.precise(),"new actual body private cursor");
                    long respawnRaw=random.snapshot().seed();
                    vitals.reviveStockScalar((scene&1)==0);
                    check(vitals.status().xpSeed()==xpSeed,"native retains XP seed across either respawn inventory policy");
                    var image=PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(8.5,64,8.5),
                            new SavedPlayerPosition.Rotation(0,0));
                    var uid=new UUID(scene+1,kind+1);files.save(uid,image);
                    var coldData=PlayerSaveFiles.readOnly(root).load(uid).orElseThrow().data();
                    int savedSeed=((IntTag)coldData.children().get("XpSeed")).value();
                    check(!coldData.children().containsKey("Random")&&!coldData.children().containsKey("random")
                            &&!coldData.children().containsKey("constructorRandom"),"no private entity stream in native save");
                    int coldId=ids.previewNextStockTrial().orElseThrow();
                    var expectedCold=StockPlayerRandom.construct(RegionCounters.Seeds.fromState(seeds.snapshot()).take(coldId,now+2));
                    var joinedCold=place(coldData,seeds,ids,now+2);
                    check(joinedCold.entityId()==coldId&&joinedCold.constructorRandom().equals(expectedCold.state()),"new cold body constructor");
                    var coldRandom=new StockPlayerRandom(joinedCold.constructorRandom());
                    var coldVitals=new StockPlayVitals(joinedCold.savedData());coldVitals.initializeSavedXpSeed(coldData,coldRandom);
                    int coldSeed=coldVitals.status().xpSeed();long coldRaw=coldRandom.snapshot().seed();
                    int nextRespawn=random.nextInt(); // cold entry cannot consume the independent respawn's cursor
                    String row=scene+"\t"+kind+"\t"+id+"\t"+Integer.toUnsignedString(Float.floatToRawIntBits(expected.yaw()))+"\t"+initial+"\t"+xpSeed+"\t"+
                            loaded+"\t"+pick+"\t"+one+"\t"+afterChoice+"\t"+next+"\t"+after+"\t"+made+"\t"+
                            Integer.toUnsignedString(Float.floatToRawIntBits(respawn.yaw()))+"\t"+respawnRaw+"\t"+savedSeed+"\t"+coldId+"\t"+
                            Integer.toUnsignedString(Float.floatToRawIntBits(expectedCold.yaw()))+"\t"+coldSeed+"\t"+coldRaw+"\t"+nextRespawn+"\t"+seeds.snapshot().next();
                    if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native player source "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                    rows++;
                    var before=coldRandom.snapshot();var foreign=new java.util.concurrent.atomic.AtomicBoolean();
                    var thread=new Thread(()->{try{coldRandom.nextInt();}catch(IllegalStateException refused){foreign.set(true);}});
                    thread.start();thread.join();check(foreign.get()&&before.equals(coldRandom.snapshot()),"foreign owner cannot draw");
                    coldRandom.retire();check(!coldRandom.available()&&!coldRandom.precise(),"dead/unknown stream not reused");
                    try{coldRandom.nextInt();throw new AssertionError("retired source drew");}catch(IllegalStateException refused){}
                }
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        if(!emit){check(rows==24&&nativeRows.size()==rows,"all native rows");System.out.println("24 native private cursor lifetimes, 72 actual placement/respawn/cold constructor cuts, 24 repaired stock inventories and physical XP seed saves, owner/retirement guards");}
    }
}
