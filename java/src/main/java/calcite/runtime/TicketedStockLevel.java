package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.ChunkDistanceManager;
import calcite.world.ChunkPos;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedChunkFeed;
import calcite.world.FreshStockLighting;
import calcite.game.BlockPos;
import java.io.IOException;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.function.LongSupplier;

/** Shared owner for player tickets and stock column work in one dimension. */
public final class TicketedStockLevel implements AutoCloseable {
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager graph=new ChunkDistanceManager(this::entityDemandChanged);
    private final TicketedStockChunks chunks;
    private record Player(ChunkPos position,boolean holds) {}
    private final Map<Integer,Player> players=new HashMap<>();
    private final Map<Long,ChunkDistanceManager.Demand> blockBodies=new LinkedHashMap<>();
    private final Map<Long,Long> fullAt=new HashMap<>(),waitingSince=new HashMap<>();
    private record Listing(long complete,long order) implements Comparable<Listing> {
        public int compareTo(Listing other){int byComplete=Long.compare(complete,other.complete);
            return byComplete!=0?byComplete:Long.compare(order,other.order);}
    }
    private final Map<Long,Listing> awaitingEntityList=new LinkedHashMap<>();
    private final Map<Long,Long> entityList=new LinkedHashMap<>();
    private long bodyClock;
    private boolean closed,dirty,blockBodiesDirty;
    private java.util.function.IntConsumer playerLeft;
    private int nextHold=-1;
    /** An independent temporary player-distance ticket, released after a respawn handoff. */
    final class SpawnHold implements AutoCloseable {
        private final ChunkPos at;
        private final int id;
        private boolean released;
        SpawnHold(ChunkPos at,int id){this.at=at;this.id=id;}
        public void close(){check();if(released)return;graph.removePlayer(at.pack(),id);dirty=true;released=true;}
    }
    SpawnHold holdSpawn(ChunkPos at){
        check();int id=nextHold;nextHold=Math.decrementExact(nextHold);
        graph.addPlayer(at.pack(),id);dirty=true;return new SpawnHold(at,id);
    }
    java.util.OptionalInt spawnSurface(int x,int z)throws IOException {
        check();var loaded=chunks.editable(new ChunkPos(x>>4,z>>4));
        if(loaded.isEmpty())return java.util.OptionalInt.empty();
        var world=loaded.orElseThrow().world();
        return java.util.OptionalInt.of(world.height(calcite.world.WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x&15,z&15));
    }

    public TicketedStockLevel(int view,int simulation,TicketedStockChunks.Storage storage,
            TicketedStockChunks.Generate generation,ExecutorService workers,boolean sky,
            SavedChunkTicks ticks,LongSupplier gameTime){
        this(view,simulation,storage,generation,workers,sky,ticks,gameTime,"minecraft:overworld");
    }
    TicketedStockLevel(int view,int simulation,TicketedStockChunks.Storage storage,
            TicketedStockChunks.Generate generation,ExecutorService workers,boolean sky,
            SavedChunkTicks ticks,LongSupplier gameTime,String dimension){
        if(view<1||view>8||simulation<1||simulation>8)throw new IllegalArgumentException("unsupported ticket range");
        graph.viewDistance(view);graph.simulationDistance(simulation);
        var bounds=dimension.equals("minecraft:overworld")?new SavedChunkFeed.Dimension(-64,24,sky)
                :new SavedChunkFeed.Dimension(0,16,sky);
        chunks=new TicketedStockChunks(graph,storage,generation,workers,sky,ticks,gameTime,bounds,this::becameFull);
    }

    /** Mutable, ticket-owned column. Call only on the world owner thread. */
    public Optional<SavedChunkFeed.LoadedChunk> editable(ChunkPos at)throws IOException{check();return chunks.editable(at);}
    public void save(ChunkPos at,FreshStockLighting.Full updated)throws IOException{check();chunks.save(at,updated);}
    public OptionalInt block(BlockPos at){
        check();Objects.requireNonNull(at);
        var pos=new ChunkPos(at.x()>>4,at.z()>>4);
        try{
            var loaded=chunks.editable(pos);
            if(loaded.isEmpty())return OptionalInt.empty();
            var world=loaded.orElseThrow().world();
            if(at.y()<world.minY()||at.y()>=world.maxYExclusive())return OptionalInt.empty();
            return OptionalInt.of(world.block(at.x()&15,at.y(),at.z()&15));
        }catch(IOException invalid){throw new IllegalStateException("could not decode held stock chunk",invalid);}
    }
    Optional<String> biome(BlockPos at){
        check();
        try{
            var chunk=chunks.editable(new ChunkPos(at.x()>>4,at.z()>>4));
            if(chunk.isEmpty())return Optional.empty();
            var world=chunk.orElseThrow().world();
            if(at.y()<world.minY()||at.y()>=world.maxYExclusive())return Optional.empty();
            int id=world.biome(at.x()&15,at.y(),at.z()&15);
            return Optional.of(((calcite.wire.NbtCodec.StringTag)calcite.world.VanillaWorldRegistries.v26_4_1()
                    .biomes().encode(id)).value());
        }catch(IOException invalid){throw new IllegalStateException("could not read biome",invalid);}
    }
    OptionalInt surface(int x,int z){
        check();
        try{
            var chunk=chunks.editable(new ChunkPos(x>>4,z>>4));
            if(chunk.isEmpty())return OptionalInt.empty();
            return OptionalInt.of(chunk.orElseThrow().world().height(calcite.world.WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x&15,z&15));
        }catch(IOException invalid){throw new IllegalStateException("could not read height",invalid);}
    }
    int light(BlockPos pos,boolean sky){
        var full=full(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(full.isEmpty())return 15;
        var light=full.orElseThrow().packet().light();
        int min=pos.y()<0?-64:0;
        // Overworld section offsets are supplied by the held column, even above y=0.
        try{
            var chunk=chunks.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
            if(chunk.isEmpty())return 15;
            min=chunk.orElseThrow().world().minY();
        }catch(IOException invalid){return 15;}
        int section=((pos.y()-min)>>4)+1;
        if(section<0)return 15;
        var mask=java.util.BitSet.valueOf(sky?light.skyMask():light.blockMask());
        var empty=java.util.BitSet.valueOf(sky?light.emptySkyMask():light.emptyBlockMask());
        if(empty.get(section))return 0;
        if(!mask.get(section))return sky?15:0;
        var layers=sky?light.sky():light.block();int index=mask.get(0,section).cardinality();
        if(index>=layers.size())return 15;
        byte[] layer=layers.get(index);int cell=(pos.y()&15)*256+(pos.z()&15)*16+(pos.x()&15);
        if((cell>>1)>=layer.length)return 15;
        return (layer[cell>>1]>>((cell&1)*4))&15;
    }

    public SavedChunkViewSource view(){check();return SavedChunkViewSource.ticketed(chunks);}
    boolean owns(SavedChunkViewSource view){check();return view.uses(chunks);}
    java.util.List<ChunkPos> fullDemand(){
        check();return graph.activeChunks().stream().filter(k->graph.fullDemand(k).isPresent()).map(ChunkPos::unpack).toList();
    }
    boolean blocksTicking(ChunkPos at) {
        check();
        long key=at.pack();
        return graph.simulationLevel(key)<=ChunkDistanceManager.BLOCK_LEVEL
                &&hasBlockBody(key);
    }

    Map<ChunkPos,ChunkDistanceManager.Demand> blockBodies() {
        check();
        var bodies=new java.util.LinkedHashMap<ChunkPos,ChunkDistanceManager.Demand>();
        blockBodies.forEach((key,demand)->bodies.put(ChunkPos.unpack(key),demand));
        return bodies;
    }

    private boolean hasBlockBody(long key) {
        var prepared=blockBodies.get(key);
        return prepared!=null&&graph.tickingDemand(key).filter(prepared::equals).isPresent();
    }

    private void settleBlockBodies() {
        blockBodies.keySet().removeIf(key->!hasBlockBody(key));
        for(long key:graph.blockDemandOrder()) {
            if(!blockBodies.containsKey(key)&&readySquare(ChunkPos.unpack(key),1))
                blockBodies.put(key,graph.tickingDemand(key).orElseThrow());
        }
        blockBodiesDirty=false;
    }

    boolean entitiesTicking(ChunkPos at) {
        check();
        long key=at.pack();
        return graph.simulationLevel(key)<=ChunkDistanceManager.ENTITY_LEVEL&&entityList.containsKey(key)
                &&chunks.ready(at).isPresent();
    }

    List<ChunkPos> entityTickingColumns() {
        check();return entityList.keySet().stream().map(ChunkPos::unpack).filter(this::entitiesTicking).toList();
    }

    Map<ChunkPos,Long> entityListing() {
        check();
        var listed=new LinkedHashMap<ChunkPos,Long>();
        entityList.forEach((key,order)->listed.put(ChunkPos.unpack(key),order));
        return listed;
    }

    private void entityDemandChanged(long key,boolean demanded) {
        if(demanded)waitingSince.put(key,++bodyClock);
        else{
            waitingSince.remove(key);awaitingEntityList.remove(key);entityList.remove(key);
        }
    }

    /** Complete the holder future in registration order; bodies enter the entity list between ticks. */
    void promoteWaitingBodies() {
        check();
        for(long key:graph.waitingChunks()) {
            var ready=lastFull(ChunkPos.unpack(key));
            if(ready==0)continue;
            long since=waitingSince.get(key);
            boolean atOnce=since>ready;
            if(graph.markEntityReady(key,atOnce)) {
                waitingSince.remove(key);
                awaitingEntityList.put(key,new Listing(atOnce?since:ready,atOnce?0:-since));
                dirty=true;
            }
        }
    }

    private long lastFull(ChunkPos center) {
        long last=0;
        for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++) {
            var at=new ChunkPos(center.x()+dx,center.z()+dz);
            if(chunks.ready(at).isEmpty())return 0;
            last=Math.max(last,fullAt.get(at.pack()));
        }
        return last;
    }

    private boolean readySquare(ChunkPos center,int radius) {
        for(int dz=-radius;dz<=radius;dz++)for(int dx=-radius;dx<=radius;dx++) {
            if(chunks.ready(new ChunkPos(center.x()+dx,center.z()+dz)).isEmpty())return false;
        }
        return true;
    }
    public java.util.Optional<calcite.world.FreshStockLighting.Full> full(ChunkPos at){check();return chunks.full(at);}
    boolean available(ChunkPos at){check();return chunks.ready(at).isPresent();}
    void pin(ChunkPos at){check();chunks.pin(at);}
    void unpin(ChunkPos at){check();chunks.unpin(at);}
    boolean startWork(ChunkPos at,boolean start)throws IOException {
        check();return chunks.advance(at,start);
    }
    private void becameFull(ChunkPos at) {
        fullAt.put(at.pack(),++bodyClock);blockBodiesDirty=true;
    }
    void stopLaunching(){check();chunks.stopLaunching();}

    void enter(int entity,AuthoritativeMovement.Snapshot player){
        check();var at=position(player);
        boolean holds=player.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR;
        if(entity<0||players.putIfAbsent(entity,new Player(at,holds))!=null)throw new IllegalStateException("duplicate ticket player");
        if(holds){graph.addPlayer(at.pack(),entity);dirty=true;}
    }
    void moved(int entity,AuthoritativeMovement.Snapshot player){
        check();var at=position(player);var old=players.get(entity);
        if(old==null)throw new IllegalStateException("ticket player is absent");
        boolean holds=player.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR;
        if(!old.position().equals(at)||old.holds()!=holds){
            if(old.holds())graph.removePlayer(old.position().pack(),entity);
            if(holds)graph.addPlayer(at.pack(),entity);
            players.put(entity,new Player(at,holds));dirty=true;
        }
    }
    void restoreTickets(java.util.List<TicketSavedData.Restored> restored){
        check();
        for(var saved:restored)if(graph.addTicket(saved.position().pack(),saved.ticket()))dirty=true;
        settleBetweenTicks();
    }

    Map<Long,Long> portalTicketTimers(){check();return graph.portalTicketTimers();}

    void ageTickets(boolean runsNormally){
        check();
        if(runsNormally&&graph.ageTickets(key->chunks.readyForTicketExpiry(ChunkPos.unpack(key))))dirty=true;
        settleBetweenTicks();
    }

    void onPlayerLeave(java.util.function.IntConsumer listener){
        check();if(playerLeft!=null)throw new IllegalStateException("ticket player exit already bound");
        playerLeft=Objects.requireNonNull(listener);
    }
    void leave(int entity){
        check();var old=players.remove(entity);
        if(old==null)return;
        try{
            if(old.holds()){graph.removePlayer(old.position().pack(),entity);dirty=true;}
        }finally{
            if(playerLeft!=null)playerLeft.accept(entity);
        }
    }
    /** Call once after all sessions have reported movement for this world tick. */
    public void settleBetweenTicks(){
        check();
        if(!dirty) {
            chunks.reapWithdrawals();
            if(blockBodiesDirty)settleBlockBodies();
            return;
        }
        for(int round=0;round<10_000;round++){
            boolean changed=graph.update();
            int dispatch=0;
            while(graph.dispatch()){changed=true;if(++dispatch>100_000)throw new IllegalStateException("ticket dispatch budget");}
            if(graph.main())changed=true;
            if(!changed){
                graph.dropUnloaded();while(graph.unload()){}
                graph.promote();chunks.reap();settleBlockBodies();
                fullAt.keySet().removeIf(key->chunks.ready(ChunkPos.unpack(key)).isEmpty());
                awaitingEntityList.entrySet().stream().sorted(Map.Entry.comparingByValue())
                        .map(Map.Entry::getKey).forEach(key->entityList.put(key,++bodyClock));
                awaitingEntityList.clear();dirty=false;return;
            }
        }
        throw new IllegalStateException("ticket graph did not settle");
    }
    private static ChunkPos position(AuthoritativeMovement.Snapshot player){
        var p=Objects.requireNonNull(player).position();return ChunkPos.containing(p.x(),p.z());
    }
    private void check(){if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("ticket level owner scope");}
    @Override public void close(){
        check();closed=true;chunks.close();players.clear();blockBodies.clear();fullAt.clear();waitingSince.clear();
        awaitingEntityList.clear();entityList.clear();
    }
}
