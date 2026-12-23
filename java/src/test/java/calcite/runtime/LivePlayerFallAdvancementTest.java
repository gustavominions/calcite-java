package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayMovementPackets;
import calcite.world.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native CAL-2990 four world-height routes through accepted Java movement packets. */
public final class LivePlayerFallAdvancementTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String CRITERION="minecraft:adventure/fall_from_world_height";
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){
        public int id(String name){return R.blockType(R.blockStates().decode(new StringTag(name)));}
        public String name(int id){return R.blockName(id);}
    };
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    record Route(String name,Vec3 start,double ground,boolean awarded,int movesPerTick){}
    private static final List<Route> ROUTES=List.of(
            new Route("slime",new Vec3(12.5,330,12.5),-59,true,1),
            new Route("shallow water",new Vec3(4.5,330,4.5),-61,true,1),
            new Route("12-deep water",new Vec3(22.5,330,22.5),-60,true,1),
            new Route("vine then water",new Vec3(8.5,330,8.5),-61,false,1),
            new Route("batched shallow water",new Vec3(4.5,330,4.5),-61,true,3));
    public static void main(String[] args)throws Exception{
        if(args.length!=2){System.err.println("requires pinned registry export and server bundle");System.exit(77);}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var catalog=StockAdvancementCatalog.load(Path.of(args[1]),registry);
        for(var route:ROUTES)fall(route,catalog);
        for(double[] sample:new double[][]{{319,-60,1},{320,-59,1},{319,-59,0},{318,-61,0},{330,-58,0}}){
            var ledger=new PlayerAdvancementLedger(catalog,null);
            ledger.fell(new Vec3(0,sample[0],0),new Vec3(0,sample[1],0),1_700_000_000_000L);
            check((ledger.snapshot()!=null)==(sample[2]==1),"pinned height boundary "+Arrays.toString(sample));
        }
        System.out.println("CAL-2990: 4 native world-height routes + batched movement, exact stock criteria and 20 health; origin survives water only");
    }
    private static void fall(Route route,StockAdvancementCatalog catalog)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);var vitals=new StockPlayVitals(null);
        inventory.ingress().attach();var ledger=new PlayerAdvancementLedger(catalog,null);
        var origins=new ArrayList<Vec3>();
        vitals.completedFall((start,end)->{origins.add(start);ledger.fell(start,end,1_700_000_000_000L);});
        try(var level=new TicketedStockLevel(2,1,new Columns(),p->{throw new AssertionError("no generation");},
                new Immediate(),false,new SavedChunkTicks(NAMES,NAMES),()->0L,new SavedChunkFeed.Dimension(-64,24,false))){
            var position=route.start();
            var initial=new AuthoritativeMovement(new AuthoritativeMovement.World(){
                public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot m,Vec3 d,boolean g){throw new AssertionError();}
                public boolean boxFree(AuthoritativeMovement.Snapshot m,Aabb b){throw new AssertionError();}
                public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot m,Aabb b,Vec3 v){throw new AssertionError();}
                public boolean noBlocksAround(AuthoritativeMovement.Snapshot m){throw new AssertionError();}
            },position,new AuthoritativeMovement.Angles(0,0));
            initial.markLoaded();level.enter(1,initial.snapshot());level.settleBetweenTicks();
            int cx=(int)Math.floor(position.x())>>4,cz=(int)Math.floor(position.z())>>4;
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var p=new ChunkPos(cx+dx,cz+dz);check(level.startWork(p,true),"start "+p);level.startWork(p,false);
                check(level.available(p),"available "+p);
            }
            var world=new LivePlayWorld(level,false,ignored->{});
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new Random(0),1,2,false,false,false);
            var cells=new LiveFluidCurrents(world,fluids);
            var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
            var collision=new MovementCollisionWorld(geometry){
                @Override public void playerMoved(AuthoritativeMovement.Snapshot m,Vec3 prior,boolean ground,boolean accepted,boolean up){
                    if(accepted)vitals.environmentMove(1,m,prior,level,cells,inventory);
                }
                @Override public void teleported(AuthoritativeMovement.Snapshot m,Vec3 p,AuthoritativeMovement.Teleport correction){
                    if(!p.equals(m.position()))vitals.environmentTeleport();
                }
            };
            var owner=new AuthoritativeMovement(collision,position,new AuthoritativeMovement.Angles(0,0));
            var packets=new PlayMotionBinding(owner,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            vitals.environmentTick(1,owner.snapshot(),level,inventory,ignored->{});
            double y=position.y();int moves=0;
            while(y>route.ground()){
                packets.beginOwnerTick();
                for(int i=0;i<route.movesPerTick()&&y>route.ground();i++){
                    y=Math.max(route.ground(),y-3.5);
                    var reply=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(position.x(),y,position.z(),
                            y==route.ground()?1:0)));
                    check(reply.result()!=null&&reply.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED,
                            route.name()+" move "+y+" "+reply.result());
                    packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));moves++;
                }
                packets.endOwnerTick(true);
                vitals.environmentTick(1,owner.snapshot(),level,inventory,ignored->{});
                if(y>route.ground()&&route.name().contains("water")&&y<route.ground()+.5)
                    check(vitals.fallDistance()==0,"water's damage distance zero");
            }
            check(vitals.health()==20,route.name()+" health="+vitals.health());
            byte[] claims=ledger.snapshot();
            check((claims!=null)==route.awarded(),route.name()+" wanted="+route.awarded()+" got="+(claims!=null)+" origin="+origins);
            if(claims!=null){
                Object saved=calcite.data.JsonReader.parseTree(new String(claims,java.nio.charset.StandardCharsets.UTF_8));
                var row=(Map<?,?>)((Map<?,?>)saved).get(CRITERION);
                check(row!=null&&Boolean.TRUE.equals(row.get("done")),"actual pinned advancement claim");
            }
            check(origins.getFirst().y()==route.start().y()-route.movesPerTick()*3.5,
                    route.name()+" starts as native player tick "+origins);
            if(!route.awarded())check(origins.size()==2&&origins.getLast().y()<=0,"vine cut the origin before water");
            check(vitals.fallDistance()==0&&moves>100,"landed once from top");
        }
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
        final Map<BlockPos,Integer> layout=new LinkedHashMap<>();
        Columns(){
            layout.put(new BlockPos(12,-60,12),state("slime_block"));
            for(int x:new int[]{4,8}){
                layout.put(new BlockPos(x,-62,x),state("stone"));layout.put(new BlockPos(x,-61,x),state("water"));
            }
            layout.put(new BlockPos(8,0,9),state("stone"));
            layout.put(new BlockPos(8,0,8),R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:vine"),
                    "properties",new CompoundTag(Map.of("south",new StringTag("true")))))));
            for(int x=20;x<=24;x++)for(int z=20;z<=24;z++){
                layout.put(new BlockPos(x,-61,z),state("glass"));
                for(int y=-60;y<=-49;y++)layout.put(new BlockPos(x,y,z),state(x==20||x==24||z==20||z==24?"glass":"water"));
            }
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos pos){
            var column=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
            var doc=ChunkNbtDocument.createFull(pos,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(fields));
            var sections=new HashMap<Integer,RuntimePalette>();
            for(var e:layout.entrySet()){
                var p=e.getKey();if(p.x()>>4!=pos.x()||p.z()>>4!=pos.z())continue;
                column.setBlock(p.x()&15,p.y(),p.z()&15,e.getValue());
                sections.computeIfAbsent(p.y()>>4,y->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                        .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
            }
            for(var e:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(e.getValue().kind(),R.blockStates(),e.getValue()));
            docs.put(pos,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,column,
                    ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            check(permit.get()&&docs.replace(pos,before,after),"storage lease");
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
}
