package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

public final class StockEnterWaterOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=1760000000000L;
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private record Scene(String name,PlayerPose pose,List<Vec3> points,Map<BlockPos,Integer> cells,boolean selected,boolean hit,int wet){}
    private record Awards(List<String> learned,List<byte[]> packets,byte[] progress,byte[] book){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void exact(byte[] a,byte[] b,String why){
        if(!Arrays.equals(a,b))throw new AssertionError(why+" mismatch "+Arrays.mismatch(a,b)+"\n"+
                new String(a,StandardCharsets.UTF_8)+"\n"+new String(b,StandardCharsets.UTF_8));
    }
    private static List<String> csv(String text,String regex){return text.equals("-")?List.of():List.of(text.split(regex));}
    private static Vec3 point(String v){var f=v.split(",");return new Vec3(Double.parseDouble(f[0]),Double.parseDouble(f[1]),Double.parseDouble(f[2]));}
    private static List<StockEnteredWater.Move> moves(Scene s){
        var out=new ArrayList<StockEnteredWater.Move>();
        for(int i=1;i<s.points.size();i++)out.add(new StockEnteredWater.Move(s.points.get(i-1),s.points.get(i)));
        return out;
    }
    private static final class Owner {
        PlayerAdvancementLedger ledger;
        PlayerRecipeBook book;
        final List<String> learned=new ArrayList<>();
        final List<byte[]> sends=new ArrayList<>();
        long now=NOW;
        Owner(PlayerAdvancementLedger ledger,PlayerRecipeBook book){this.ledger=ledger;this.book=book;}
        void reward(PlayerAdvancementLedger.Reward reward){
            eq(0,reward.experience());eq(1,reward.recipes().size());
            try{edit(reward.recipes().getFirst());}catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        }
        private void unlocked(String id){
            check(book.knows(id),"book learnt before trigger");
            learned.add(id);
            for(var reward:ledger.recipe(id,now))reward(reward);
        }
        void edit(String id)throws java.io.IOException{
            var result=StockRecipeBookEdit.apply(book,true,id,this::unlocked);
            sends.addAll(result.packets());
        }
        void clear(){learned.clear();sends.clear();}
    }
    private static void verify(Awards a,Owner owner,byte[] last,String label)throws Exception{
        eq(a.learned,owner.learned);eq(a.packets.size(),owner.sends.size());
        for(int i=0;i<a.packets.size();i++)exact(a.packets.get(i),owner.sends.get(i),label+" recipe packet "+i);
        byte[] snapshot=owner.ledger.snapshot();if(snapshot==null)snapshot=last;
        exact(a.progress,snapshot,label+" progress bytes");
        exact(a.book,NbtCodec.writeNetwork(owner.book.pack()),label+" recipe book bytes");
    }
    private static void persist(Path root,UUID id,Owner owner)throws Exception{
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var data=PlayerSaveFiles.withPose(new CompoundTag(Map.of("recipeBook",owner.book.pack())),
                DIM,new SavedPlayerPosition.Position(4.5,80,4.5),new SavedPlayerPosition.Rotation(0,0));
        saves.save(id,data);
        var bytes=owner.ledger.snapshot();
        if(bytes!=null){
            var receipts=new ArrayList<byte[]>();new PlayerProgressFiles(root).saveAdvancementsSnapshot(id,bytes,receipts::add);
            eq(1,receipts.size());exact(bytes,receipts.getFirst(),"durable player progress receipt");
        }
    }
    private static Owner cold(Path root,UUID id,StockAdvancementCatalog catalog,PlayerRecipeBook.Catalog recipes)throws Exception{
        var data=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(id).orElseThrow().data();
        var progress=new PlayerProgressFiles(root).load(PlayerProgressFiles.Kind.ADVANCEMENTS,id).orElseThrow();
        return new Owner(new PlayerAdvancementLedger(catalog,progress),PlayerRecipeBook.fromSaved(recipes,data).orElseThrow());
    }
    private static void nativeGeometry(List<Scene> scenes,StockAdvancementCatalog catalog){
        int water=0,plain=0,outside=0,plans=0;
        for(var l:catalog.triggeredBy("minecraft:enter_block"))if(catalog.waterEntryPlan(l.criterion().conditions()))plans++;
        eq(11,plans);
        for(var s:scenes){
            var lookup=(java.util.function.Function<BlockPos,OptionalInt>)p->OptionalInt.of(s.cells.getOrDefault(p,0));
            var got=StockEnteredWater.contacts(moves(s),s.points.getLast(),s.pose,lookup);
            if(!s.selected){eq(StockEnteredWater.Contact.OUTSIDE_SCOPE,got);outside++;}
            else if(s.hit){eq(StockEnteredWater.Contact.WATER,got);water++;}
            else{eq(StockEnteredWater.Contact.NONE,got);plain++;}
            if(s.name.equals("thin-above-fluid")){check(s.hit,"native water block contact");eq(0,s.wet);}
        }
        eq(18,scenes.size());eq(3,outside);
        eq(StockEnteredWater.Contact.OUTSIDE_SCOPE,StockEnteredWater.contacts(List.of(),new Vec3(4.5,80,4.5),PlayerPose.STANDING,p->OptionalInt.empty()));
        eq(StockEnteredWater.Contact.OUTSIDE_SCOPE,StockEnteredWater.contacts(List.of(new StockEnteredWater.Move(new Vec3(0,80,0),new Vec3(1,80,1))),
                new Vec3(1,80,1),PlayerPose.STANDING,p->OptionalInt.of(0)));
        eq(StockEnteredWater.Contact.OUTSIDE_SCOPE,StockEnteredWater.contacts(List.of(),new Vec3(0,1e12,0),
                PlayerPose.STANDING,p->{throw new AssertionError("out-of-owner position read terrain");}));
        System.out.println("18 native inside_blocks scenes: "+water+" selected water hits, "+plain+" no contact, "+outside+" outside scope; 11 exact stock criteria; fluid-only and unheld refused");
    }
    private static AuthoritativeMovement.Profile profile(PlayerPose pose,AuthoritativeMovement.Mode mode){
        var b=new AuthoritativeMovement.Body(pose,1,.6F,mode==AuthoritativeMovement.Mode.SPECTATOR,false,false,false,0,.08,true);
        return new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,b);
    }
    private static final class Motion {
        final StockPlayVitals vitals=new StockPlayVitals(null);
        final StockPlayInventoryOwner inventory=new StockPlayInventoryOwner(null,0,()->true);
        final AuthoritativeMovement movement;
        final PlayMotionBinding packets;
        final TicketedStockLevel level;
        Motion(Owner owner,TicketedStockLevel level,LiveSimulationHooks hooks,Scene scene,AuthoritativeMovement.Mode mode)throws Exception{
            this.level=level;
            inventory.ingress().attach();vitals.bindEnteredWater(owner.ledger::hasWaterEntryListeners,
                    ()->owner.ledger.enteredWater(owner.now,owner::reward));
            var geometry=new LiveMovementGeometry(level::block,MovementShapeCatalog.builtin(),BlockRaycast.Border.widest(),-64,320);
            var world=new MovementCollisionWorld(geometry){
                @Override public void playerMoved(AuthoritativeMovement.Snapshot m,Vec3 from,boolean ground,boolean accepted,boolean up){
                    if(accepted)vitals.environmentMove(1,m,from,level,hooks.currents(),inventory);
                }
                @Override public void teleported(AuthoritativeMovement.Snapshot m,Vec3 old,AuthoritativeMovement.Teleport correction){
                    if(!old.equals(m.position()))vitals.environmentTeleport();
                }
            };
            var start=scene.points.getFirst();var zero=new Vec3(0,0,0);
            movement=new AuthoritativeMovement(world,new AuthoritativeMovement.Physics(start,zero,false,false,false,false,null,false),
                    new AuthoritativeMovement.Angles(0,0),profile(scene.pose,mode));
            packets=new PlayMotionBinding(movement,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        }
        void contact(Scene scene)throws Exception{
            settle();
            if(scene.points.size()>1){
                packets.beginOwnerTick();
                for(int i=1;i<scene.points.size();i++){
                    var p=scene.points.get(i);
                    var got=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(p.x(),p.y(),p.z(),0)));
                    check(got.result()!=null&&got.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED,
                            scene.name+" existing movement rejected: "+got.result());
                    packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                }
                packets.endOwnerTick(true);
                settle();
            }
        }
        void settle(){vitals.environmentTick(1,movement.snapshot(),level,inventory,ignored->{});}
    }
    private static void physical(List<Scene> scenes,Awards fresh,Awards partial,Awards repeat,Awards coldRepeat,
            StockAdvancementCatalog catalog,PlayerRecipeBook.Catalog recipes,PinnedVanillaRegistrySnapshot registry,Path assets)throws Exception{
        var tmp=Files.createTempDirectory("stock-enter-water");var root=tmp.resolve("world");
        int physical=0,accepted=0,persisted=0;
        var claims=new LinkedHashMap<UUID,byte[]>();
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var pubs=new LiveBlockPublications();
                try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                    world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);
                    var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var hooks=world.liveHooks(DIM).orElseThrow();var live=hooks.world();
                        for(var scene:scenes){
                            // Unknown/hazard and specialized fluid shapes are scope controls in the direct
                            // witness, not a new gameplay admission. Only real selected ordinary rows run.
                            if(!scene.selected)continue;
                            var originals=new LinkedHashMap<BlockPos,Integer>();
                            for(var e:scene.cells.entrySet()){
                                originals.put(e.getKey(),live.state(e.getKey()).orElseThrow());
                                if(!originals.get(e.getKey()).equals(e.getValue()))
                                    check(live.replace(e.getKey(),e.getValue(),2).isPresent(),scene.name+" physical water seed");
                                eq(e.getValue(),level.block(e.getKey()).orElseThrow());
                            }
                            var player=new UUID(63,physical+1);
                            var owner=new Owner(new PlayerAdvancementLedger(catalog,null),new PlayerRecipeBook(recipes));
                            var motion=new Motion(owner,level,hooks,scene,AuthoritativeMovement.Mode.SURVIVAL);
                            motion.contact(scene);physical++;accepted+=scene.points.size()-1;
                            if(scene.hit){
                                verify(fresh,owner,null,scene.name);
                                check(!owner.ledger.hasWaterEntryListeners(),"completed water listeners left active");
                                persist(root,player,owner);claims.put(player,fresh.progress);persisted++;
                                var reopened=cold(root,player,catalog,recipes);
                                eq(null,reopened.ledger.snapshot());
                                new Motion(reopened,level,hooks,scene,AuthoritativeMovement.Mode.SURVIVAL).contact(scene);
                                verify(repeat,reopened,fresh.progress,scene.name+" cold repeat");
                            }else{
                                eq(List.of(),owner.learned);eq(List.of(),owner.sends);eq(null,owner.ledger.snapshot());
                            }
                            if(scene.name.equals("still")){
                                var spectator=new Owner(new PlayerAdvancementLedger(catalog,null),new PlayerRecipeBook(recipes));
                                new Motion(spectator,level,hooks,scene,AuthoritativeMovement.Mode.SPECTATOR).contact(scene);
                                eq(null,spectator.ledger.snapshot());eq(List.of(),spectator.sends);
                                // Actual existing recipe grants for three known boats, saved and
                                // cold reopened before entering the water block.
                                var partialId=new UUID(63,99);
                                var seeded=new Owner(new PlayerAdvancementLedger(catalog,null),new PlayerRecipeBook(recipes));
                                seeded.now=NOW-1000;for(var id:List.of("minecraft:acacia_boat","minecraft:oak_boat","minecraft:spruce_boat"))seeded.edit(id);
                                persist(root,partialId,seeded);
                                var loaded=cold(root,partialId,catalog,recipes);
                                new Motion(loaded,level,hooks,scene,AuthoritativeMovement.Mode.SURVIVAL).contact(scene);
                                verify(partial,loaded,null,"cold partial");
                                persist(root,partialId,loaded);claims.put(partialId,partial.progress);persisted++;
                                var loadedAgain=cold(root,partialId,catalog,recipes);
                                new Motion(loadedAgain,level,hooks,scene,AuthoritativeMovement.Mode.SURVIVAL).contact(scene);
                                verify(coldRepeat,loadedAgain,partial.progress,"cold partial repeat");
                            }
                            if(!scene.name.equals("seam"))for(var e:originals.entrySet())
                                if(live.state(e.getKey()).orElseThrow()!=e.getValue())
                                    check(live.replace(e.getKey(),e.getValue(),2).isPresent(),scene.name+" restore fixture water");
                        }
                        // A genuine absent column stays absent; no ticket or generator route.
                        check(level.block(new BlockPos(200,80,200)).isEmpty(),"unheld state exposed");
                        live.flush();
                    }finally{for(var h:holds)h.close();}
                }
            }
            for(var entry:claims.entrySet()){
                exact(entry.getValue(),Files.readAllBytes(root.resolve("players/advancements/"+entry.getKey()+".json")),"cold physical advancement");
                var loaded=cold(root,entry.getKey(),catalog,recipes);
                eq(null,loaded.ledger.snapshot());check(!loaded.ledger.hasWaterEntryListeners(),"cold water listeners reactivated");
            }
            eq(15,physical);eq(claims.size(),persisted);
            System.out.println(physical+" actual held movement scenes; "+accepted+" accepted packet moves; "+persisted+
                    " durable player advancement+recipe book files, cold and duplicate suppression; spectator unselected");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        var config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        var assets=Path.of(config);var reg=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var catalog=StockAdvancementCatalog.load(assets.resolve("server-26.4.1.jar"),reg);
        var recipes=PinnedStockRecipeBook.load(assets.resolve("recipe-book.tsv")).catalog();
        var scenes=new ArrayList<Scene>();var awards=new HashMap<String,Awards>();
        try(var in=Objects.requireNonNull(StockEnterWaterOwnerTest.class.getResourceAsStream("stock-enter-water-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t",-1);
                if(f[0].equals("geometry")){
                    var points=csv(f[3],";").stream().map(StockEnterWaterOwnerTest::point).toList();
                    var cells=new LinkedHashMap<BlockPos,Integer>();
                    for(var cell:csv(f[4],";")){var c=cell.split(",");cells.put(new BlockPos(Integer.parseInt(c[0]),Integer.parseInt(c[1]),Integer.parseInt(c[2])),Integer.parseInt(c[3]));}
                    scenes.add(new Scene(f[1],PlayerPose.valueOf(f[2].toUpperCase(Locale.ROOT)),points,Map.copyOf(cells),
                            Boolean.parseBoolean(f[5]),!f[6].equals("-"),Integer.parseInt(f[7])));
                }else awards.put(f[1],new Awards(csv(f[2],","),csv(f[3],";").stream().map(HexFormat.of()::parseHex).toList(),
                        HexFormat.of().parseHex(f[4]),HexFormat.of().parseHex(f[5])));
            }
        }
        nativeGeometry(scenes,catalog);
        eq(4,awards.size());eq(11,awards.get("fresh").learned.size());eq(8,awards.get("cold-partial").learned.size());
        var fake=catalog.definition("minecraft:recipes/transportation/acacia_boat");
        var unverified=new PlayerAdvancementLedger(new StockAdvancementCatalog(Map.of(fake.id(),fake),Map.of()),null);
        check(!unverified.hasWaterEntryListeners(),"synthetic water criterion admitted");
        physical(scenes,awards.get("fresh"),awards.get("cold-partial"),awards.get("repeat"),awards.get("cold-repeat"),catalog,recipes,reg,assets);
    }
}
