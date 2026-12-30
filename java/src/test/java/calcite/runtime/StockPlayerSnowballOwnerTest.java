package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class StockPlayerSnowballOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(5.5,80.5,5.5);
    private static final calcite.game.BlockPos SENSOR=new calcite.game.BlockPos(10,80,5);
    private static final UUID PLAYER=new UUID(63,889);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int BALL=StockItemData.id("minecraft:snowball");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final CompoundTag SAVED=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var p=new ChunkPos(dx,dz);var doc=ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain(root),p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long end=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>end)throw new AssertionError("held snowball column unavailable "+p);Thread.sleep(1);
        }
    }
    private static final long NOW=12345;
    private static final Vec3 KNOWN=new Vec3(.06,-.12,.04);
    private static final float[] YAWS={0,90,-90,179.9F,23.5F,-45.2F,126.75F,-179.9F};
    private static final float[] PITCHES={0,12.25F,-30,65,-72,89,-89,15.2F};
    private static Snapshot motion(int i,Mode mode){
        var at=new Vec3(5.25+(i%4)*.125,80.5,7.375+((i/4)%4)*.125);
        var physics=new Physics(at,KNOWN,i%2==0,false,false,false,null,false);
        var profile=new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER);
        return new Snapshot(physics,new Angles(YAWS[i%8],PITCHES[(i/8+i)%8]),profile,at,at,KNOWN,0,0,0,false,0,true,false);
    }
    private static void row(DataOutputStream out,byte[] packet)throws IOException{out.writeInt(packet.length);out.write(packet);}
    private record Shot(LiveSnowballs.View view,List<byte[]> packets,long next,int remaining){}
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null)calcite.test.StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        List<String> reference;try(var in=Objects.requireNonNull(StockPlayerSnowballOwnerTest.class.getResourceAsStream("stock-player-snowball-native.tsv"))){
            reference=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var rawReference=reference.stream().filter(s->s.startsWith("row\t")).toList();
        var first=reference.stream().filter(s->s.startsWith("first\t")).findFirst().orElseThrow().split("\t")[1];
        var total=reference.getLast();
        Path temp=Files.createTempDirectory("stock-player-snowballs");var shots=new ArrayList<Shot>();
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root);
            byte[] expectedImage;long levelNext,seedNext;
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);
                var pubs=new LiveBlockPublications();
                try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                    var ids=new StockEntityIds();int playerEntity=ids.getAsInt();check(playerEntity==1,"existing player allocated first");
                    save.stockConstructorSeeds().take(playerEntity,NOW);
                    world.bindEntityIds(ids,NOW);world.bindFunctionRunner(ignored->{});
                    world.stockGameRules().set("random_tick_speed",0);world.stockGameRules().set("spawn_mobs",0);
                    var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    try{
                        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(dx,dz));
                        level.promoteWaitingBodies();level.settleBetweenTicks();
                        var hooks=world.liveHooks(DIM).orElseThrow();var items=world.liveItems(DIM).orElseThrow();
                        hooks.productionArrowVibrationSources(items,Set.of(PLAYER));
                        var tracker=new LiveSnowballTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:snowball"));
                        var levelRandom=new StockLevelRandom(431);var seedSound=hooks.stockLevelSoundSeeds();
                        check(seedSound!=null,"existing level sound source");
                        for(int i=0;i<64;i++){
                            boolean creative=i%5==0;int count=i%3==0?1:16;
                            var mode=creative?Mode.CREATIVE:Mode.SURVIVAL;var current=motion(i,mode);
                            var inventory=new StockPlayInventoryOwner(null,0,()->true);inventory.ingress().attach();inventory.withMode(()->mode);
                            var stats=new PlayerStatistics(false);inventory.bindStatistics(stats);
                            var hand=i%2==0?PlayerBlockUse.Hand.MAIN:PlayerBlockUse.Hand.OFF;int slot=hand==PlayerBlockUse.Hand.MAIN?36:45;
                            inventory.inventory().setMenuSlot(slot,new Stack(BALL,count,List.of()));
                            var output=new ArrayList<byte[]>();var other=new ArrayList<byte[]>();var swings=new ArrayList<PlayerBlockUse.Hand>();
                            var input=new LiveBlockUseIngress(hooks.world(),hooks.blocks(),inventory,()->current,()->false,-64,320,
                                    p->true,p->false,box->true,ignored->{},items,false,MovementShapeCatalog.builtin(),PLAYER);
                            input.withPlayerEntity(playerEntity);
                            input.withStockSnowballLaunch(levelRandom,seedSound,()->Set.of(PLAYER),other::add,
                                    (shot,send)->{try{tracker.pairStockLaunch(shot,current.position(),2,c->true,level::entitiesListed,playerEntity,0).forEach(send);}
                                        catch(IOException failure){throw new UncheckedIOException(failure);}},
                                    swings::add);
                            check(input.bucketInAir(hand,current,output::add,c->true),"actual held stock use "+i);
                            var shot=items.snowballViews().getLast();
                            check(shot.entity()==i+2&&shot.nativeLaunch()&&shot.owner().equals(PLAYER),"exact fresh constructor receipt "+i);
                            check(output.size()>=(creative?5:6)&&other.size()==1&&Arrays.equals(other.getFirst(),output.getFirst()),"immediate identical sound");
                            check(creative?output.size()==5:true,"creative did not send phantom consumption inventory");
                            var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(output.getFirst());
                            check(sound.source()==PlaySoundPackets.Source.NEUTRAL&&sound.holder() instanceof PlaySoundPackets.Registered,"native neutral registered throw sound");
                            check(swings.equals(List.of(hand))&&stats.value("minecraft:used","minecraft:snowball")==1,"native accepted use swing/stat "+i);
                            var remaining=inventory.inventory().menuSlot(slot);
                            int rest=remaining==null?0:remaining.count();
                            check(rest==(creative?count:count-1),"native hand consumption "+i);
                            check(tracker.refresh(items.snowballViews(),items.snowballBursts(),current.position(),2,c->true,level::entitiesListed,uuid->1).isEmpty(),
                                    "immediate native pairing was not repeated "+i);
                            check(items.snowballBursts().isEmpty(),"no delayed duplicate throw sound");
                            if(i==0){
                                var firstPair=new LiveSnowballTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:snowball"));
                                check(firstPair.pairStockLaunch(shot,current.position(),2,c->true,level::entitiesListed,playerEntity,9).size()==4,
                                        "immediate standalone pairing");
                                var impact=firstPair.refresh(List.of(),List.of(
                                        new LiveSnowballs.Burst(9,shot.entity(),shot.position(),false,.4f),
                                        new LiveSnowballs.Burst(10,shot.entity(),shot.position(),true,0)),
                                        current.position(),2,c->true,level::entitiesListed,uuid->1);
                                check(impact.size()==2&&Arrays.equals(impact.getFirst(),
                                        PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(shot.entity(),(byte)3))),
                                        "first same-turn impact retained, old sounds excluded");
                            }
                            long next=WorldgenRandom.Legacy.fromState(items.bodyRandomState(shot.uuid()).orElseThrow()).nextLong();
                            shots.add(new Shot(shot,List.copyOf(output.subList(0,5)),next,rest));
                        }
                        levelNext=levelRandom.nextLong();seedNext=save.stockConstructorSeeds().snapshot().next();
                        world.flushItemTransfers(DIM);
                        var rows=save.stockEntityStorage(DIM).read(CENTER).entities();
                        check(rows.size()==64,"64 durable physical births");
                        var byId=new HashMap<UUID,CompoundTag>();for(var row:rows)byId.put(LiveItemEntities.uuid(row.children().get("UUID")),row);
                        var all=new ByteArrayOutputStream();var totals=new DataOutputStream(all);
                        for(int i=0;i<shots.size();i++){
                            var shot=shots.get(i);var tag=byId.get(shot.view.uuid());check(tag!=null,"physical native owner UUID");
                            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                            for(byte[] packet:shot.packets)row(out,packet);row(out,NbtCodec.writeNetwork(tag));
                            out.writeLong(shot.next);out.writeInt(shot.remaining);
                            byte[] actual=bytes.toByteArray();
                            var got="row\t"+i+"\t"+actual.length+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(actual));
                            if(!got.equals(rawReference.get(i))){
                                if(i==0){var nativeBytes=HexFormat.of().parseHex(first);
                                    for(int j=0;j<Math.min(nativeBytes.length,actual.length);j++)if(nativeBytes[j]!=actual[j]){
                                        System.err.println("first native divergence "+j+" got "+HexFormat.of().formatHex(actual)+" native "+first);break;}}
                                throw new AssertionError(got+" expected "+rawReference.get(i));
                            }
                            totals.write(actual);
                        }
                        totals.writeLong(levelNext);totals.writeLong(seedNext);expectedImage=all.toByteArray();
                    }finally{for(var h:holds)h.close();}
                }
            }
            var image=expectedImage.length+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(expectedImage));
            check(("64\t"+image).equals(total),"whole native throw/body/sound image");
            var physical=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(CENTER).entities();
            check(physical.size()==64,"cold physical snowball roots");
            var recovered=new HashSet<UUID>();
            for(var t:physical)recovered.add(LiveItemEntities.uuid(t.children().get("UUID")));
            check(recovered.equals(new HashSet<>(shots.stream().map(s->s.view.uuid()).toList())),"cold roots and body identity");
            System.out.println("64 actual ordinary held stock snowball throws, 320 exact native birth packets and "+expectedImage.length+" bytes native raw image, 64 cold physical roots; no duplicate throw sounds");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
