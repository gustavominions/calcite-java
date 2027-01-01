package calcite.world;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.runtime.DeclaredEntityStorage;
import calcite.wire.NbtCodec;
import static calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Entity-sidecar storage under an exclusively owned world lease. Unknown entities are retained. */
public final class ItemEntityAnvil {
    public record Snapshot(ChunkPos position, Optional<String> digest, CompoundTag root, List<CompoundTag> entities) {
        public Snapshot {
            Objects.requireNonNull(position); Objects.requireNonNull(digest); Objects.requireNonNull(root);
            entities = List.copyOf(entities);
        }
        /** Read-only own native display payloads of this actual cold
         * sidecar. Original roots, body, unresolved contents and order
         * remain authoritative; this is not an entity admission or saver. */
        public List<StockDisplayPayload> stockDisplays(){
            var out=new ArrayList<StockDisplayPayload>();
            for(int i=0;i<entities.size();i++){
                var view=StockDisplayPayload.read(i,entities.get(i));if(view!=null)out.add(view);
            }
            return List.copyOf(out);
        }
        /** Detached native armor stand own pose/flags of actual physical
         * rows; no live stand, permission or equipment action is enabled. */
        public List<StockArmorStandPayload> stockArmorStands(){
            var out=new ArrayList<StockArmorStandPayload>();
            for(int i=0;i<entities.size();i++){
                var view=StockArmorStandPayload.read(i,entities.get(i));if(view!=null)out.add(view);
            }
            return List.copyOf(out);
        }
        /** Detached native ordinary vehicle own-data rows only; no live
         * vehicle, cargo transfer, loot resolution or authority. */
        public List<StockVehiclePayload> stockVehicles(){
            var out=new ArrayList<StockVehiclePayload>();
            for(int i=0;i<entities.size();i++){
                var view=StockVehiclePayload.read(i,entities.get(i));if(view!=null)out.add(view);
            }
            return List.copyOf(out);
        }
    }
    private record Clear(boolean external,byte[] record) {
        boolean matches(Clear actual) {
            return external==actual.external && Arrays.equals(record,actual.record);
        }
    }
    private record Publication(byte[] payload,Clear clear) {}
    private record Region(int x,int z) {}
    @FunctionalInterface interface Journal {
        void beforeWrite(Map<ChunkPos,byte[]> compressed) throws IOException;
    }
    private final Path directory;
    private final Journal journal;
    private final boolean coalescedOrdinarySync,coupledOnly;
    enum FencePhase { JOURNALED, WRITTEN, SYNCED }
    @FunctionalInterface interface FenceWitness {void observe(FencePhase phase,ChunkPos region,AnvilRegionFile held)throws IOException;}
    private FenceWitness fenceWitness;
    private boolean writeStarted;
    public ItemEntityAnvil(Path directory) { this(directory,null); }
    ItemEntityAnvil(Path directory,Journal journal) {this(directory,journal,false);}
    ItemEntityAnvil(Path directory,Journal journal,boolean coalesce) {this(directory,journal,coalesce,false);}
    private ItemEntityAnvil(Path directory,Journal journal,boolean coalesce,boolean coupledOnly) {
        this.coupledOnly=coupledOnly;this.directory=Objects.requireNonNull(directory).toAbsolutePath().normalize();
        this.journal=journal;
        coalescedOrdinarySync=coalesce&&journal!=null;
    }
    static ItemEntityAnvil coupledReader(Path directory){return new ItemEntityAnvil(directory,null,false,true);}
    synchronized void observeOrdinaryFence(FenceWitness witness)throws IOException{
        if(!coalescedOrdinarySync||writeStarted||fenceWitness!=null)throw new IOException("entity fence witness must precede ordinary journaled writes");
        fenceWitness=Objects.requireNonNull(witness);
    }
    private void observe(FencePhase phase,Region region,AnvilRegionFile held)throws IOException{
        if(fenceWitness!=null)fenceWitness.observe(phase,new ChunkPos(region.x,region.z),held);
    }

    /**
     * Explicit named-only sidecar view retaining this region/journal owner and
     * an immutable declaration registry. The normal stock saver is unchanged.
     */
    public DeclaredEntityStorage declaredStorage(TypedItemEntityRegistry registry) {
        return new DeclaredEntityStorage(this,registry);
    }

    private Map<ChunkPos,StartupSidecarRead<Snapshot>> startupReads;
    private StartupSidecarRead.Stats startupStats;
    static StartupSidecarRead<Snapshot> captureStartup(Path directory,ChunkPos pos,long remaining)throws IOException{
        return captureStartup(directory,pos,remaining,null);
    }
    static StartupSidecarRead<Snapshot> captureStartup(Path directory,ChunkPos pos,long remaining,StartupRegionReads scope)throws IOException{
        return StartupSidecarRead.capture(directory,pos,remaining,b->decode(pos,b),scope);
    }
    synchronized void bindStartupReads(Map<ChunkPos,StartupSidecarRead<Snapshot>> reads,StartupSidecarRead.Stats stats){
        if(writeStarted||startupStats!=null)throw new IllegalStateException("startup entity reads already bound");
        startupReads=new java.util.HashMap<>(reads);startupStats=stats;
    }
    public synchronized Snapshot read(ChunkPos pos) throws IOException {
        var receipt=startupReads==null?null:startupReads.remove(pos);
        if(receipt!=null){
            if(startupReads.isEmpty())startupReads=null;
            StartupSidecarRead.Resolved<Snapshot> current=null;
            try{current=receipt.revalidate(directory,pos);}catch(IOException changed){/* actual ordinary owner rereads */}
            startupStats.consume(receipt,current!=null&&current.reused());
            if(current!=null)return current.reused()?current.decoded():
                    current.raw()==null?absent(pos):decode(pos,current.raw());
        }
        var bytes = bytes(pos);
        return bytes.isEmpty() ? absent(pos) : decode(pos,bytes.orElseThrow());
    }

    private static Snapshot absent(ChunkPos pos) {
        return new Snapshot(pos,Optional.empty(),EntityChunkData.writeCurrent(pos,List.of()),List.of());
    }

    private static Snapshot decode(ChunkPos pos,byte[] bytes)throws IOException {
        var named = NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS);
        if (!(named.tag() instanceof CompoundTag root)) throw new IOException("entity sidecar root is not a compound");
        try {
            var decoded = EntityChunkData.readCurrent(pos, root);
            Tag members = root.children().get("Entities");
            // Native EntityStorage loads an omitted list as empty. The enclosing slot still exists.
            boolean typed = members == null || members instanceof ListTag list
                    && list.elements().size() == decoded.entities().size()
                    && (list.elements().isEmpty() || list.elementType() == 10);
            if (decoded.placement() != EntityChunkData.Placement.RIGHT || !decoded.diagnostics().isEmpty() || !typed)
                throw new IOException("unsafe entity sidecar at " + pos);
            return new Snapshot(pos, Optional.of(SavedWorldWritePlan.digest(bytes)), root, decoded.entities());
        } catch (IllegalArgumentException invalid) { throw new IOException("unsupported entity sidecar at " + pos, invalid); }
    }
    /** Exact existing inline sidecar prepared by a held ordinary block-drop
     * owner. No new region, foreign root, external stream or entity removal. */
    public record CoupledDrop(ChunkPos at,int beforeStamp,int afterStamp,byte[] before,byte[] after){
        public CoupledDrop{
            Objects.requireNonNull(at);before=before==null?null:before.clone();after=after.clone();
        }
        @Override public byte[] before(){return before==null?null:before.clone();}
        @Override public byte[] after(){return after.clone();}
    }
    public synchronized CoupledDrop prepareCoupledDrop(Snapshot prior,CompoundTag drop,int timestamp)throws IOException{
        return prepareCoupledDrop(prior,drop,timestamp,false);
    }
    public synchronized CoupledDrop prepareCoupledDrop(Snapshot prior,CompoundTag drop,int timestamp,boolean allowAbsent)throws IOException{
        var at=prior.position();
        if(!coupledOnly||!prior.entities().isEmpty()||prior.digest().isEmpty()&&!allowAbsent)
            throw new IOException("coupled drop requires an owned empty inline or explicitly absent slot");
        try(var file=AnvilRegionFile.openExistingDurable(directory,at.regionX(),at.regionZ())){
            if(!Files.notExists(directory.resolve(at.externalFilename()),LinkOption.NOFOLLOW_LINKS))
                throw new IOException("coupled drop refuses external entity sidecar");
            byte[] old=file.readInlineRecord(at).orElse(null);
            if((old==null)!=prior.digest().isEmpty()||old==null&&!allowAbsent)
                throw new IOException("coupled entity inline/absent receipt changed");
            if(!read(at).equals(prior))throw new IOException("coupled entity snapshot changed");
            var fields=new LinkedHashMap<String,Tag>(prior.root().children());
            fields.put("Entities",new ListTag(10,List.of(drop)));
            byte[] next=AnvilCompression.DEFLATE.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
            if(next.length+5>255L*4096)throw new IOException("coupled entity exceeds inline slot");
            file.checkEncodedReplacePreflight(at,next.length,AnvilCompression.DEFLATE);
            return new CoupledDrop(at,file.timestamp(at),timestamp,old,next);
        }
    }
    private static Snapshot inlineDropSnapshot(ChunkPos pos,byte[] raw)throws IOException{
        if(raw.length<6||java.nio.ByteBuffer.wrap(raw).getInt()!=raw.length-4)
            throw new IOException("invalid coupled entity frame");
        return decode(pos,AnvilCompression.fromId(Byte.toUnsignedInt(raw[4])).decompress(Arrays.copyOfRange(raw,5,raw.length)));
    }
    private static byte[] dropAfterInline(CoupledDrop drop){
        byte[] packed=drop.after();
        return java.nio.ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }
    /** Validate exactly one generated ordinary loose stock stack, with no
     * changed prior root fields or alternate entity type/owner. */
    static void validateCoupledDrop(CoupledDrop drop,BlockPos source,String expectedItem)throws IOException{
        if(!drop.at().equals(new ChunkPos(source.x()>>4,source.z()>>4)))throw new IOException("coupled drop not in source column");
        var old=drop.before()==null?absent(drop.at()):inlineDropSnapshot(drop.at(),drop.before());
        var next=inlineDropSnapshot(drop.at(),dropAfterInline(drop));
        if(!old.entities().isEmpty()||next.entities().size()!=1)throw new IOException("coupled drop is not one exact ordinary append");
        var entity=next.entities().getFirst();var fields=entity.children();
        var priorRoot=new LinkedHashMap<>(old.root().children());priorRoot.put("Entities",new ListTag(10,List.of(entity)));
        if(!new CompoundTag(priorRoot).equals(next.root()))throw new IOException("coupled drop changed enclosing entity document");
        var expected=StockItemData.toSavedPlay(new calcite.wire.ScalarItemStacks.Stack(StockItemData.id(expectedItem),1,List.of()));
        var shape=java.util.Set.of("id","UUID","Pos","Motion","Rotation","Fire","Air","Invulnerable","PortalCooldown","fall_distance","OnGround","Health","Age","PickupDelay","Item");
        if(!fields.keySet().equals(shape)||!new StringTag("minecraft:item").equals(fields.get("id"))
                ||!expected.equals(fields.get("Item"))||!(fields.get("UUID") instanceof IntArrayTag uuid)||uuid.value().length!=4
                ||!new ShortTag((short)5).equals(fields.get("Health"))||!new ShortTag((short)0).equals(fields.get("Age"))
                ||!new ShortTag((short)10).equals(fields.get("PickupDelay"))||!new ByteTag((byte)0).equals(fields.get("OnGround"))
                ||!new ShortTag((short)0).equals(fields.get("Fire"))||!new ShortTag((short)300).equals(fields.get("Air"))
                ||!new ByteTag((byte)0).equals(fields.get("Invulnerable"))||!new IntTag(0).equals(fields.get("PortalCooldown"))
                ||!new DoubleTag(0).equals(fields.get("fall_distance")))
            throw new IOException("coupled entity is not an exact ordinary newborn block drop");
        var position=dropVector(fields.get("Pos"),3,6);var speed=dropVector(fields.get("Motion"),3,6);var angle=dropVector(fields.get("Rotation"),2,5);
        if(position[0]<source.x()+.25||position[0]>=source.x()+.75||
                position[1]<source.y()+.125||position[1]>=source.y()+.75||
                position[2]<source.z()+.25||position[2]>=source.z()+.75||
                Math.abs(speed[0])>.1||Math.abs(speed[2])>.1||speed[1]!=.2||angle[0]<0||angle[0]>360||angle[1]!=0)
            throw new IOException("coupled ordinary newborn item geometry differs");
        if(!Arrays.equals(drop.after(),AnvilCompression.DEFLATE.compress(NbtCodec.writeNamed(new Named("",next.root())))))
            throw new IOException("coupled entity payload is not exact ordinary encoding");
    }
    private static double[] dropVector(Tag tag,int length,int kind)throws IOException{
        if(!(tag instanceof ListTag list)||list.elementType()!=kind||list.elements().size()!=length)throw new IOException("invalid coupled entity vector");
        double[] out=new double[length];
        for(int i=0;i<length;i++){
            var n=BlockEntitySaveOracle.number(list.elements().get(i));
            if(n==null||!Double.isFinite(out[i]=n.doubleValue()))throw new IOException("nonfinite coupled entity vector");
        }
        return out;
    }
    enum DropPhase { BEFORE, AFTER }
    private static DropPhase coupledPhase(AnvilRegionFile file,CoupledDrop drop)throws IOException{
        byte[] actual=file.readInlineRecord(drop.at()).orElse(null);
        int stamp=file.timestamp(drop.at());
        if(stamp==drop.afterStamp()&&Arrays.equals(actual,dropAfterInline(drop)))return DropPhase.AFTER;
        if(stamp==drop.beforeStamp()&&Arrays.equals(actual,drop.before()))return DropPhase.BEFORE;
        throw new IOException("coupled entity image is neither exact before nor after");
    }
    synchronized DropPhase coupledPhase(CoupledDrop drop)throws IOException{
        if(!Files.notExists(directory.resolve(drop.at().externalFilename()),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("coupled entity external stream");
        try(var file=AnvilRegionFile.openReadOnly(directory,drop.at().regionX(),drop.at().regionZ())){return coupledPhase(file,drop);}
    }
    public synchronized Snapshot verifyCoupledDropAfter(CoupledDrop drop)throws IOException{
        if(!coupledOnly||coupledPhase(drop)!=DropPhase.AFTER)throw new IOException("coupled live item lacks exact durable sidecar");
        return read(drop.at());
    }
    synchronized void preflightCoupledDrop(CoupledDrop drop)throws IOException{
        if(coupledPhase(drop)==DropPhase.AFTER)return;
        try(var file=AnvilRegionFile.openExistingDurable(directory,drop.at().regionX(),drop.at().regionZ())){
            if(coupledPhase(file,drop)!=DropPhase.BEFORE)throw new IOException("coupled entity preflight source changed");
            file.checkEncodedReplacePreflight(drop.at(),drop.after().length,AnvilCompression.DEFLATE);
        }
    }
    synchronized void rollForwardCoupledDrop(CoupledDrop drop,DropPhase phase)throws IOException{
        if(coupledPhase(drop)!=phase)throw new IOException("coupled entity phase changed");
        if(phase==DropPhase.AFTER)return;
        try(var file=AnvilRegionFile.openExistingDurable(directory,drop.at().regionX(),drop.at().regionZ())){
            if(coupledPhase(file,drop)!=phase)throw new IOException("coupled entity changed before replay");
            file.writePreflightCompressed(drop.at(),drop.after(),AnvilCompression.DEFLATE,drop.afterStamp());file.force();
            if(coupledPhase(file,drop)!=DropPhase.AFTER)throw new IOException("coupled entity readback differs");
        }
    }

    /** Sole ordinary dirt item picked up by the actual local loaded actor.
     * The physical before-image remains exact even if its in-memory native
     * body advanced since the last checkpoint. Native empty save is a clear. */
    public record CoupledPickup(ChunkPos at,int beforeStamp,int afterStamp,byte[] before,byte[] live,double x,double y,double z){
        public CoupledPickup{Objects.requireNonNull(at);before=before.clone();live=live.clone();}
        @Override public byte[] before(){return before.clone();}
        @Override public byte[] live(){return live.clone();}
    }
    public synchronized CoupledPickup prepareCoupledPickup(Snapshot prior,CompoundTag live,calcite.game.Vec3 actor,int timestamp)throws IOException{
        if(!coupledOnly||prior.digest().isEmpty()||prior.entities().size()!=1)throw new IOException("coupled pickup lacks sole physical item");
        var at=prior.position();
        try(var file=AnvilRegionFile.openExistingDurable(directory,at.regionX(),at.regionZ())){
            if(!Files.notExists(directory.resolve(at.externalFilename()),LinkOption.NOFOLLOW_LINKS)||!read(at).equals(prior))
                throw new IOException("coupled pickup physical source changed");
            byte[] before=file.readInlineRecord(at).orElseThrow(()->new IOException("coupled pickup inline slot missing"));
            var receipt=new CoupledPickup(at,file.timestamp(at),timestamp,before,NbtCodec.writeNamed(new Named("",live)),actor.x(),actor.y(),actor.z());
            validateCoupledPickup(receipt);file.checkReplacePreflight(at);return receipt;
        }
    }
    static String validateCoupledPickup(CoupledPickup pickup)throws IOException{
        var prior=inlineDropSnapshot(pickup.at(),pickup.before());
        if(prior.entities().size()!=1)throw new IOException("coupled pickup source contains other entities");
        var old=prior.entities().getFirst();
        var named=NbtCodec.readNamed(pickup.live(),NbtCodec.DEFAULT_LIMITS);
        if(!named.name().isEmpty()||!(named.tag() instanceof CompoundTag live))throw new IOException("invalid coupled live pickup body");
        var a=old.children();var b=live.children();var uuid=calcite.game.EntityUuids.read(a.get("UUID"));
        if(!(a.get("Item") instanceof CompoundTag saved)||!(saved.children().get("id") instanceof StringTag key)||
                !key.value().equals("minecraft:dirt")&&!DeclaredStockHarvest.supportedDrop(key.value()))
            throw new IOException("coupled pickup item is not the supported ordinary harvest");
        String name=key.value();
        var item=StockItemData.toSavedPlay(new calcite.wire.ScalarItemStacks.Stack(StockItemData.id(name),1,List.of()));
        if(uuid==null||!uuid.equals(calcite.game.EntityUuids.read(b.get("UUID")))||
                !new StringTag("minecraft:item").equals(a.get("id"))||!a.get("id").equals(b.get("id"))||
                !item.equals(a.get("Item"))||!item.equals(b.get("Item"))||a.containsKey("Owner")||a.containsKey("Thrower")||
                b.containsKey("Owner")||b.containsKey("Thrower")||a.containsKey("NoGravity")||b.containsKey("NoGravity"))
            throw new IOException("coupled pickup changed item identity/stack/owner");
        var oldAge=BlockEntitySaveOracle.number(a.get("Age"));var nextAge=BlockEntitySaveOracle.number(b.get("Age"));
        if(oldAge==null||nextAge==null||oldAge.intValue()<0||nextAge.intValue()<oldAge.intValue()||nextAge.intValue()>80||
                !new ShortTag((short)0).equals(b.get("PickupDelay"))||!new ShortTag((short)5).equals(b.get("Health")))
            throw new IOException("coupled pickup not exact bounded ready item age");
        var from=dropVector(a.get("Pos"),3,6);var pos=dropVector(b.get("Pos"),3,6);dropVector(b.get("Motion"),3,6);
        if(!ChunkPos.containing(from[0],from[2]).equals(pickup.at())||!ChunkPos.containing(pos[0],pos[2]).equals(pickup.at())||
                !ChunkPos.containing(pickup.x(),pickup.z()).equals(pickup.at())||!Double.isFinite(pickup.x())||!Double.isFinite(pickup.y())||!Double.isFinite(pickup.z())||
                Math.abs(pos[0]-from[0])>4||Math.abs(pos[1]-from[1])>4||Math.abs(pos[2]-from[2])>4||
                !calcite.game.PlayerPose.STANDING.box(new calcite.game.Vec3(pickup.x(),pickup.y(),pickup.z()),1).inflate(1,.5,1)
                        .intersects(new calcite.game.Aabb(pos[0]-.125,pos[1],pos[2]-.125,pos[0]+.125,pos[1]+.25,pos[2]+.125)))
            throw new IOException("coupled live item not in actual bounded pickup contact");
        return name;
    }
    private static DropPhase pickupPhase(AnvilRegionFile file,CoupledPickup pickup)throws IOException{
        var raw=file.readInlineRecord(pickup.at());int stamp=file.timestamp(pickup.at());
        if(raw.isEmpty()&&stamp==pickup.afterStamp())return DropPhase.AFTER;
        if(raw.isPresent()&&stamp==pickup.beforeStamp()&&Arrays.equals(raw.get(),pickup.before()))return DropPhase.BEFORE;
        throw new IOException("coupled pickup source is neither exact inline before nor known clear");
    }
    synchronized DropPhase pickupPhase(CoupledPickup pickup)throws IOException{
        if(!Files.notExists(directory.resolve(pickup.at().externalFilename()),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("coupled pickup external sidecar");
        try(var file=AnvilRegionFile.openReadOnly(directory,pickup.at().regionX(),pickup.at().regionZ())){return pickupPhase(file,pickup);}
    }
    synchronized void preflightCoupledPickup(CoupledPickup pickup)throws IOException{
        if(pickupPhase(pickup)==DropPhase.AFTER)return;
        try(var file=AnvilRegionFile.openExistingDurable(directory,pickup.at().regionX(),pickup.at().regionZ())){
            if(pickupPhase(file,pickup)!=DropPhase.BEFORE)throw new IOException("coupled pickup preflight source changed");
            file.checkReplacePreflight(pickup.at());
        }
    }
    synchronized void rollForwardCoupledPickup(CoupledPickup pickup,DropPhase phase)throws IOException{
        if(pickupPhase(pickup)!=phase)throw new IOException("coupled pickup phase changed");
        if(phase==DropPhase.AFTER)return;
        try(var file=AnvilRegionFile.openExistingDurable(directory,pickup.at().regionX(),pickup.at().regionZ())){
            if(pickupPhase(file,pickup)!=phase)throw new IOException("coupled pickup changed before clear");
            file.clearInlinePreflight(pickup.at(),pickup.before(),pickup.afterStamp());file.force();
            if(pickupPhase(file,pickup)!=DropPhase.AFTER)throw new IOException("coupled pickup clear readback differs");
        }
    }
    public synchronized Snapshot verifyCoupledPickupAfter(CoupledPickup pickup)throws IOException{
        if(!coupledOnly||pickupPhase(pickup)!=DropPhase.AFTER)throw new IOException("coupled pickup lacks durable clear");
        return read(pickup.at());
    }

    /** Read-only evidence that the actual saved entity slot contains no
     * rows. Absent slot is native empty storage. Keep external streams
     * (even a decoded empty one) outside this narrow inline/absent proof;
     * unreadable or malformed storage still throws. */
    public synchronized boolean provesEmpty(ChunkPos pos)throws IOException {
        var external=directory.resolve(pos.externalFilename());
        if(!Files.notExists(external,LinkOption.NOFOLLOW_LINKS))return false;
        var snapshot=read(pos);
        return snapshot.entities().isEmpty()&&Files.notExists(external,LinkOption.NOFOLLOW_LINKS);
    }

    /** Install generated entities only into an absent sidecar, preserving every existing section. */
    public synchronized boolean initializeIfAbsent(ChunkPos pos,List<CompoundTag> entities,int timestamp,
                                                   Runnable beginWrite)throws IOException {
        var prior=read(pos);
        if(prior.digest().isPresent())return false;
        write(Map.of(pos,prior),Map.of(pos,List.copyOf(entities)),timestamp,beginWrite);
        return true;
    }
    private Optional<byte[]> bytes(ChunkPos pos) throws IOException {
        try (var region = AnvilRegionFile.openReadOnly(directory, pos.regionX(), pos.regionZ())) {
            if (!region.diagnostics().isEmpty()) throw new IOException("unsafe entity region at " + pos);
            return region.read(pos);
        } catch (NoSuchFileException missing) {
            Path region = directory.resolve("r." + pos.regionX() + "." + pos.regionZ() + ".mca");
            if (!Files.notExists(region, LinkOption.NOFOLLOW_LINKS)) throw missing;
            return Optional.empty();
        }
    }

    private Clear clearWitness(AnvilRegionFile region,ChunkPos pos)throws IOException {
        boolean external=region.isExternal(pos);
        var sidecar=directory.resolve(pos.externalFilename());
        if(external) {
            if(!Files.isRegularFile(sidecar,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("entity slot clear requires a regular external stream at "+pos);
        } else if(!Files.notExists(sidecar,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("entity slot clear refuses an external or orphan sidecar at "+pos);
        var record=external ? region.readJournalRecord(pos) : region.readInlineRecord(pos);
        return new Clear(external,record.orElseThrow(()->new IOException("entity slot disappeared before clear at "+pos)));
    }
    /** Narrow no-rescue handoff: existing inline roots only, no entity
     * creation/removal, passenger trees, external streams or large capture.
     * The ordinary writer still compares every exact current source again. */
    synchronized boolean existingCheckpoint(Map<ChunkPos,Snapshot> before,
            Map<ChunkPos,List<CompoundTag>> after)throws IOException {
        if(journal!=null||coupledOnly||before.isEmpty()||before.size()>16||!before.keySet().equals(after.keySet()))return false;
        long held=0;
        for(var entry:before.entrySet()){
            var at=entry.getKey();var prior=entry.getValue();var rows=after.get(at);
            if(prior.digest().isEmpty()||!at.equals(prior.position())||rows.isEmpty()||rows.size()!=prior.entities().size()
                    ||!sameCheckpointRoots(prior.entities(),rows))return false;
            var fields=new LinkedHashMap<String,Tag>(prior.root().children());
            fields.put("Entities",new ListTag(10,new ArrayList<Tag>(rows)));
            byte[] next=NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
            if(next.length>(512<<10))return false;
            try(var file=AnvilRegionFile.openReadOnly(directory,at.regionX(),at.regionZ())){
                if(!file.diagnostics().isEmpty()||file.isExternal(at)||
                        !Files.notExists(directory.resolve(at.externalFilename()),LinkOption.NOFOLLOW_LINKS))return false;
                var raw=file.read(at).orElse(null);
                if(raw==null||raw.length>(512<<10)||!prior.digest().equals(Optional.of(SavedWorldWritePlan.digest(raw))))return false;
                held+=raw.length+(long)next.length;if(held>(16L<<20))return false;
            }
        }
        return true;
    }
    synchronized Map<ChunkPos,Snapshot> writeExistingCheckpoint(Map<ChunkPos,Snapshot> before,
            Map<ChunkPos,List<CompoundTag>> after,int timestamp,Runnable beginWrite)throws IOException{
        if(!existingCheckpoint(before,after))throw new IOException("existing stock entity checkpoint source changed");
        return write(before,after,timestamp,beginWrite);
    }
    private static boolean sameCheckpointRoots(List<CompoundTag> before,List<CompoundTag> after){
        var seen=new HashSet<IntArrayTag>();
        for(int i=0;i<before.size();i++){
            var old=before.get(i).children();var next=after.get(i).children();
            if(!(old.get("UUID") instanceof IntArrayTag id)||id.value().length!=4||!nonzeroUuid(id)||!seen.add(id)
                    ||!id.equals(next.get("UUID"))||!(old.get("id") instanceof StringTag type)||!type.equals(next.get("id"))
                    ||old.containsKey("Passengers")||next.containsKey("Passengers"))return false;
        }
        return true;
    }

    /**
     * Compare all inputs and prepare all compressed bodies before writing any member. A failed
     * multi-region write can be partial and must be treated as an uncertain world save.
     */
    public synchronized Map<ChunkPos,Snapshot> write(Map<ChunkPos,Snapshot> before,
            Map<ChunkPos,List<CompoundTag>> entities, int timestamp, Runnable beginWrite) throws IOException {
        return write(before,entities,timestamp,beginWrite,journal);
    }
    synchronized Map<ChunkPos,Snapshot> write(Map<ChunkPos,Snapshot> before,Map<ChunkPos,List<CompoundTag>> entities,
            int timestamp,Runnable beginWrite,Journal journal)throws IOException {
        Objects.requireNonNull(beginWrite);
        var cut=capture(before,entities,timestamp,journal);
        return publish(cut,beginWrite,true).accept(cut);
    }

    // The physical generations belong to this exclusive store. The live owner
    // separately retires dirty columns only after accepting their exact baselines.
    private long generation;
    static final class EntitySaveCut {
        private final ItemEntityAnvil owner;
        private final long generation;
        private final int timestamp;
        private final Journal journal;
        private final Map<ChunkPos,Snapshot> before,after;
        private final Map<ChunkPos,Publication> edits;
        private final StockWorldRescue.OrdinaryEntityIntent journalIntent;
        private boolean issued;
        private EntitySaveCut(ItemEntityAnvil owner,int timestamp,Journal journal,Map<ChunkPos,Snapshot> before,
                              Map<ChunkPos,Snapshot> after,Map<ChunkPos,Publication> edits){
            this.owner=owner;this.generation=owner.generation;this.timestamp=timestamp;this.journal=journal;
            this.before=Map.copyOf(before);this.after=Map.copyOf(after);
            // Preserve the previous sorted journal and physical batch order.
            this.edits=java.util.Collections.unmodifiableMap(edits);
            this.journalIntent=!edits.isEmpty()&&journal==owner.journal&&journal instanceof StockWorldRescue.OrdinaryEntityJournal ordinary
                    ?ordinary.capture(journalRecords()):null;
        }
        StockWorldRescue.OrdinaryEntityIntent journalIntent(){return journalIntent;}
        /** Exact Calx-format compressed rows. A known clear has no payload;
         * an absent-to-empty no-op has no entry. Never lend mutable cut bytes. */
        Map<ChunkPos,byte[]> journalRecords(){
            var records=new LinkedHashMap<ChunkPos,byte[]>();
            edits.forEach((at,edit)->records.put(at,edit.payload==null?null:edit.payload.clone()));
            return java.util.Collections.unmodifiableMap(records);
        }
    }
    static final class EntitySaveReceipt {
        private final EntitySaveCut cut;
        private final long issuedGeneration;
        private final StockWorldRescue.OrdinaryEntityReceipt journalReceipt;
        private boolean accepted;
        private EntitySaveReceipt(EntitySaveCut cut,long issuedGeneration,StockWorldRescue.OrdinaryEntityReceipt journalReceipt){
            this.cut=cut;this.issuedGeneration=issuedGeneration;this.journalReceipt=journalReceipt;
        }
        StockWorldRescue.OrdinaryEntityReceipt journalReceipt(){return journalReceipt;}
        Map<ChunkPos,Snapshot> accept(EntitySaveCut expected)throws IOException{
            synchronized(cut.owner){
                if(expected!=cut||accepted||cut.owner.generation!=issuedGeneration)
                    throw new IOException("foreign, stale or already accepted entity save receipt");
                if(cut.journalIntent!=null&&(journalReceipt==null||!journalReceipt.matches(cut.journalIntent)))
                    throw new IOException("ordinary entity save receipt lacks its exact durable journal intent");
                accepted=true;return cut.after;
            }
        }
    }
    /** Freeze an ordinary store's actual input sources and fully encoded
     * output before opening any writable region or appending to its journal. */
    synchronized EntitySaveCut capture(Map<ChunkPos,Snapshot> before,Map<ChunkPos,List<CompoundTag>> entities,
            int timestamp)throws IOException{return capture(before,entities,timestamp,journal);}
    private EntitySaveCut capture(Map<ChunkPos,Snapshot> before,Map<ChunkPos,List<CompoundTag>> entities,
            int timestamp,Journal journal)throws IOException{
        if(coupledOnly)throw new IOException("coupled entity reader has no ordinary publication owner");
        if (!before.keySet().equals(entities.keySet())) throw new IllegalArgumentException("entity write keys differ");
        var ordered = before.keySet().stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();
        var result = new LinkedHashMap<ChunkPos,Snapshot>();
        var edits = new LinkedHashMap<ChunkPos,Publication>();
        for (var pos : ordered) {
            var prior = before.get(pos);
            if (!pos.equals(prior.position()) || !read(pos).digest().equals(prior.digest()))
                throw new IOException("entity sidecar changed before save at " + pos);
            var rows = new ArrayList<Tag>(entities.get(pos));
            if(rows.isEmpty()){
                // EntityStorage clears a known slot, but never materializes an already absent one.
                var empty=absent(pos);
                result.put(pos,empty);
                if(prior.digest().isPresent()){
                    try(var region=AnvilRegionFile.openReadOnly(directory,pos.regionX(),pos.regionZ())){
                        if(!region.diagnostics().isEmpty())throw new IOException("unsafe entity region at "+pos);
                        var witness=clearWitness(region,pos);
                        if(!region.read(pos).map(SavedWorldWritePlan::digest).equals(prior.digest()))
                            throw new IOException("entity sidecar changed before clear at "+pos);
                        edits.put(pos,new Publication(null,witness));
                    }
                }
                continue;
            }
            var fields = new LinkedHashMap<String,Tag>(prior.root().children());
            fields.put("Entities", new ListTag(10, rows));
            var root = new CompoundTag(fields);
            byte[] body = NbtCodec.writeNamed(new NbtCodec.Named("", root));
            var checked=decode(pos,body);
            result.put(pos,checked);
            edits.put(pos,new Publication(AnvilCompression.DEFLATE.compress(body),null));
        }
        return new EntitySaveCut(this,timestamp,journal,before,result,edits);
    }
    /** Publish one delayed cut. Even no-op absent slots are compared again;
     * no writable handle is opened until all prior sources still match. */
    synchronized EntitySaveReceipt publish(EntitySaveCut cut,Runnable beginWrite)throws IOException{
        return publish(cut,beginWrite,false);
    }
    private EntitySaveReceipt publish(EntitySaveCut cut,Runnable beginWrite,boolean immediate)throws IOException{
        Objects.requireNonNull(beginWrite);
        if(cut.owner!=this||cut.generation!=generation||cut.issued)
            throw new IOException("foreign, stale or already issued entity save cut");
        cut.issued=true;
        // An attempted journal/write may be uncertain even without a positive
        // receipt. A sibling of this cut must not silently retry that attempt.
        long issuedGeneration=++generation;
        var before=cut.before;var result=cut.after;var edits=cut.edits;
        // The scalar caller captured in the same critical section and just
        // performed this read. Delayed cuts do not get that shortcut.
        if(!immediate)for(var prior:before.values())
            if(!read(prior.position()).digest().equals(prior.digest()))
                throw new IOException("entity sidecar changed before save at "+prior.position());
        int timestamp=cut.timestamp;Journal journal=cut.journal;
        var clearRegions=new HashSet<Region>();
        var regions = new LinkedHashMap<Region,AnvilRegionFile>();
        var byRegion = new LinkedHashMap<Region,List<Map.Entry<ChunkPos,Publication>>>();
        for(var entry:edits.entrySet()){
            var pos=entry.getKey();
            var key=new Region(pos.regionX(),pos.regionZ());
            if(entry.getValue().clear()!=null)clearRegions.add(key);
            byRegion.computeIfAbsent(key,ignored->new ArrayList<>()).add(entry);
        }
        var deferred=new HashSet<Region>();
        // The normal bound owner alone may choose a final fence.
        // Generated/compound caller-supplied journal callbacks keep their
        // existing write path, even on the same storage object.
        if(coalescedOrdinarySync&&journal==this.journal)
            for(var group:byRegion.entrySet())if(coalescible(group.getKey(),group.getValue(),before,result))
                deferred.add(group.getKey());
        StockWorldRescue.OrdinaryEntityReceipt journalReceipt=null;
        try {
            for (var entry : edits.entrySet()) {
                var pos=entry.getKey();
                var edit=entry.getValue();
                var key = new Region(pos.regionX(), pos.regionZ());
                var region = regions.get(key);
                if (region == null) {
                    region = deferred.contains(key)?AnvilRegionFile.openExistingInlineDeferred(directory,key.x(),key.z())
                            :clearRegions.contains(key) ? AnvilRegionFile.openForReplay(directory,key.x(),key.z(),false)
                            : AnvilRegionFile.open(directory, key.x(), key.z(), true);
                    regions.put(key, region);
                    if (!region.diagnostics().isEmpty()) throw new IOException("unsafe writable entity region");
                }
                if(edit.clear()!=null)region.checkReplacePreflight(pos);
                else region.checkEncodedReplacePreflight(pos,edit.payload().length,AnvilCompression.DEFLATE);
            }
            // Recheck after obtaining the writable handles, before the first payload.
            for (var entry : edits.entrySet()) {
                var pos=entry.getKey();
                var edit=entry.getValue();
                var key=new Region(pos.regionX(),pos.regionZ());
                var region = regions.get(key);
                if(deferred.contains(key)&&(region.isExternal(pos)||!Files.notExists(directory.resolve(pos.externalFilename()),LinkOption.NOFOLLOW_LINKS)))
                    throw new IOException("coalesced inline entity source changed: "+pos);
                var actual = region.read(pos).map(SavedWorldWritePlan::digest);
                if (!actual.equals(before.get(pos).digest())) throw new IOException("entity region changed at " + pos);
                if(edit.clear()!=null&&!edit.clear().matches(clearWitness(region,pos)))
                    throw new IOException("entity slot changed before clear at "+pos);
            }
            if(cut.journalIntent!=null){
                // The exact framed intent was frozen at capture, before
                // writable handles. Only its durable tick/base is bound here.
                journalReceipt=((StockWorldRescue.OrdinaryEntityJournal)journal).append(cut.journalIntent);
                if(!journalReceipt.matches(cut.journalIntent))
                    throw new IOException("ordinary entity durable journal intent changed");
            }else if(!edits.isEmpty()&&journal!=null){
                journal.beforeWrite(cut.journalRecords());
            }
            if (!edits.isEmpty()){writeStarted=true;beginWrite.run();}
            for (var region : byRegion.entrySet()){
                var key=region.getKey();var held=regions.get(key);boolean late=deferred.contains(key);
                if(late)observe(FencePhase.JOURNALED,key,held);
                publishRegion(held,region.getValue(),timestamp);
                if(late){
                    observe(FencePhase.WRITTEN,key,held);
                    held.force();
                    observe(FencePhase.SYNCED,key,held);
                }
            }
        } finally {
            IOException failure = null;
            for (var region : regions.values()) try { region.close(); }
            catch (IOException error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
            if (failure != null) throw failure;
        }
        return new EntitySaveReceipt(cut,issuedGeneration,journalReceipt);
    }

    /** Existing inline coalescible ordinary source, lent to the named
     * mixed coordinator. No new MCA, external sidecar or new entity kind.
     * The original CAS and packed cut are checked on held descriptors. */
    final class PreparedMixed implements AutoCloseable {
        private final EntitySaveCut cut;
        private final List<StockPoiPeriodicCut.Identity> parents;
        private final Map<Region,List<Map.Entry<ChunkPos,Publication>>> groups;
        private final LinkedHashMap<Region,AnvilRegionFile> files=new LinkedHashMap<>();
        private final Map<Region,StockPoiPeriodicCut.Identity> identities=new LinkedHashMap<>();
        private final Map<ChunkPos,byte[]> before=new LinkedHashMap<>();
        private boolean used,closed;
        private long heldBytes;
        long heldBytes(){return heldBytes;}
        private PreparedMixed(EntitySaveCut cut,List<StockPoiPeriodicCut.Identity> parents,
                Map<Region,List<Map.Entry<ChunkPos,Publication>>> groups){
            this.cut=cut;this.parents=parents;this.groups=groups;
        }
        private void verifyParents()throws IOException{for(var parent:parents)parent.verify();}
        private void verifySources()throws IOException{
            verifyParents();
            for(var group:groups.entrySet()){
                var key=group.getKey();var file=files.get(key);identities.get(key).verify();
                if(!file.diagnostics().isEmpty())throw new IOException("unsafe mixed entity region");
                for(var row:group.getValue()){
                    var at=row.getKey();var edit=row.getValue();
                    if(file.isExternal(at)||!Files.notExists(directory.resolve(at.externalFilename()),LinkOption.NOFOLLOW_LINKS)||
                            !Arrays.equals(file.read(at).orElse(null),before.get(at)))
                        throw new IOException("mixed entity source changed "+at);
                    if(edit.clear()!=null){
                        file.checkReplacePreflight(at);
                        if(!edit.clear().matches(clearWitness(file,at)))throw new IOException("mixed entity clear source changed");
                    }else file.checkEncodedReplacePreflight(at,edit.payload().length,AnvilCompression.DEFLATE);
                }
            }
        }
        StockWorldRescue.OrdinaryEntityIntent ready()throws IOException{
            synchronized(ItemEntityAnvil.this){
                if(used||closed||cut.issued||cut.generation!=generation)throw new IOException("stale mixed entity cut");
                verifySources();return cut.journalIntent;
            }
        }
        java.util.Set<Object> identities(){return identities.values().stream().map(StockPoiPeriodicCut.Identity::key).collect(java.util.stream.Collectors.toUnmodifiableSet());}
        EntitySaveReceipt publish(StockWorldRescue.OrdinaryEntityReceipt journalReceipt,Runnable beginWrite)throws IOException{
            synchronized(ItemEntityAnvil.this){
                if(journalReceipt==null||!journalReceipt.matches(ready()))throw new IOException("foreign mixed entity journal receipt");
                used=true;cut.issued=true;long issuedGeneration=++generation;writeStarted=true;
                beginWrite.run();verifySources();
                for(var group:groups.entrySet()){
                    var key=group.getKey();var file=files.get(key);
                    observe(FencePhase.JOURNALED,key,file);verifySourcesFor(key);
                    publishRegion(file,group.getValue(),cut.timestamp);
                    observe(FencePhase.WRITTEN,key,file);file.force();
                    observe(FencePhase.SYNCED,key,file);
                    for(var row:group.getValue()){
                        var at=row.getKey();var payload=row.getValue().payload();
                        var exact=payload==null?null:java.nio.ByteBuffer.allocate(5+payload.length).putInt(payload.length+1).put((byte)2).put(payload).array();
                        if(!Arrays.equals(exact,file.readJournalRecord(at).orElse(null)))throw new IOException("mixed entity physical result differs "+at);
                    }
                    identities.get(key).verify();verifyParents();
                }
                close();verifyParents();for(var identity:identities.values())identity.verify();
                return new EntitySaveReceipt(cut,issuedGeneration,journalReceipt);
            }
        }
        // Earlier regions have already physically advanced. Check only
        // this still-held original before-image before its own write.
        private void verifySourcesFor(Region key)throws IOException{
            verifyParents();identities.get(key).verify();
            var file=files.get(key);
            for(var row:groups.get(key)){
                var at=row.getKey();
                if(file.isExternal(at)||!Files.notExists(directory.resolve(at.externalFilename()),LinkOption.NOFOLLOW_LINKS)||
                        !Arrays.equals(file.read(at).orElse(null),before.get(at)))
                    throw new IOException("mixed entity region changed "+at);
                if(row.getValue().clear()!=null&&!row.getValue().clear().matches(clearWitness(file,at)))
                    throw new IOException("mixed entity clear source changed");
            }
        }
        Map<ChunkPos,Snapshot> accept(EntitySaveReceipt receipt)throws IOException{return receipt.accept(cut);}
        @Override public void close()throws IOException{
            if(closed)return;closed=true;IOException failure=null;
            for(var file:files.values())try{file.close();}catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(failure!=null)throw failure;
        }
    }
    synchronized PreparedMixed prepareMixed(EntitySaveCut cut,Path root)throws IOException{
        if(!coalescedOrdinarySync||cut.owner!=this||cut.issued||cut.generation!=generation||
                cut.journal!=journal||cut.journalIntent==null||cut.edits.isEmpty()||
                !cut.edits.keySet().equals(cut.before.keySet())||cut.edits.size()>16)return null;
        var parents=StockPoiPeriodicCut.parents(root,directory);if(parents==null)return null;
        var groups=new LinkedHashMap<Region,List<Map.Entry<ChunkPos,Publication>>>();
        for(var row:cut.edits.entrySet())groups.computeIfAbsent(new Region(row.getKey().regionX(),row.getKey().regionZ()),
                ignored->new ArrayList<>()).add(row);
        for(var group:groups.entrySet())if(!coalescible(group.getKey(),group.getValue(),cut.before,cut.after))return null;
        var ready=new PreparedMixed(cut,parents,groups);boolean retained=false;long bytes=0;
        var fileKeys=new HashSet<Object>();
        try{
            for(var group:groups.entrySet()){
                var key=group.getKey();
                var path=directory.resolve(new ChunkPos(key.x<<5,key.z<<5).regionFilename());
                var identity=StockPoiPeriodicCut.Identity.capture(path,false);
                if(identity==null||!fileKeys.add(identity.key()))return null;
                var file=AnvilRegionFile.openExistingInlineDeferred(directory,key.x,key.z);
                ready.files.put(key,file);ready.identities.put(key,identity);
                for(var row:group.getValue()){
                    var at=row.getKey();var raw=file.read(at).orElse(null);
                    if(raw==null||!cut.before.get(at).digest().orElse("").equals(SavedWorldWritePlan.digest(raw)))return null;
                    var packed=row.getValue().payload();
                    if((bytes+=raw.length+(packed==null?0:2L*packed.length+5))>(16L<<20))return null;
                    ready.before.put(at,raw);
                }
            }
            ready.heldBytes=bytes;ready.ready();retained=true;return ready;
        }finally{if(!retained)ready.close();}
    }

    private boolean coalescible(Region key,List<Map.Entry<ChunkPos,Publication>> edits,Map<ChunkPos,Snapshot> before,Map<ChunkPos,Snapshot> after)throws IOException{
        if(edits.isEmpty()||edits.size()>16)return false;
        long held=0;var identities=new HashSet<IntArrayTag>();
        for(var edit:edits){
            var pos=edit.getKey();var publication=edit.getValue();var packed=publication.payload;
            var source=before.get(pos);var prior=ordinaryStationaryStone(source);
            if(prior==null||source.digest().isEmpty()||!identities.add(prior.uuid()))return false;
            var target=after.get(pos);
            if(packed==null){
                // Ordinary last-tick loose-item deletion uses the same held
                // inline descriptor and exact clear witness as a retained
                // body. Other clears keep the original exclusive path.
                var clear=publication.clear;
                if(clear==null||clear.external||target==null||!target.position.equals(pos)
                        ||target.digest.isPresent()||!target.entities.isEmpty()
                        ||!new ShortTag((short)(calcite.game.DroppedItem.LIFETIME-1)).equals(source.entities.getFirst().children().get("Age")))return false;
                held+=clear.record.length;
            }else{
                if((packed.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256
                        ||!prior.equals(ordinaryStationaryStone(target)))return false;
                held+=packed.length;
            }
            if(held>(16L<<20))return false;
        }
        // No external/current missing sidecars in the actual region. The
        // still-held writable descriptor rechecks these exact source bodies.
        try(var file=AnvilRegionFile.openReadOnly(directory,key.x,key.z)){
            if(!file.diagnostics().isEmpty())throw new IOException("unsafe ordinary entity source region");
            for(var edit:edits){
                var pos=edit.getKey();
                if(file.isExternal(pos)||!Files.notExists(directory.resolve(pos.externalFilename()),LinkOption.NOFOLLOW_LINKS))return false;
                if(!file.hasChunk(pos))throw new IOException("coalesced ordinary entity source disappeared: "+pos);
                // The existing writable-owner recheck below verifies every
                // exact decoded source digest, avoiding an extra decode here.
            }
        }
        return true;
    }

    // Actual stock loose-item save includes these optional shared body
    // fields after a tick. Unknown/custom/rider/owner/transfer or moving
    // state stays in the original sync path; no data is normalized here.
    private static final java.util.Set<String> ORDINARY_ROOT=java.util.Set.of("DataVersion","Position","Entities");
    private static final java.util.Set<String> ORDINARY_ITEM=java.util.Set.of("id","UUID","Pos","NoGravity","Item","Health","Age","PickupDelay","Motion","Rotation",
            "fall_distance","OnGround","PortalCooldown","invulnerable_time");
    private static final java.util.Set<String> ORDINARY_STACK=java.util.Set.of("id","count");
    private static final StringTag ITEM_ID=new StringTag("minecraft:item"),STONE_ID=new StringTag("minecraft:stone");
    private static final ByteTag NO_GRAVITY=new ByteTag((byte)1);
    private record StationaryStoneIdentity(IntArrayTag uuid,ListTag position){}
    private static StationaryStoneIdentity ordinaryStationaryStone(Snapshot snapshot){
        if(snapshot==null||!snapshot.root.children().keySet().equals(ORDINARY_ROOT)
                ||snapshot.entities.size()!=1)return null;
        var f=snapshot.entities.getFirst().children();var at=snapshot.position;
        if(!ORDINARY_ITEM.containsAll(f.keySet())||!ITEM_ID.equals(f.get("id"))
                ||!(f.get("UUID") instanceof IntArrayTag uuid)||!nonzeroUuid(uuid)
                ||!(f.get("Pos") instanceof ListTag pos)||pos.elementType()!=6||pos.elements().size()!=3
                ||!(pos.elements().get(0) instanceof DoubleTag x)||!Double.isFinite(x.value())||(long)Math.floor(x.value()/16)!=at.x()
                ||!(pos.elements().get(1) instanceof DoubleTag y)||!Double.isFinite(y.value())||y.value()<-64||y.value()>320
                ||!(pos.elements().get(2) instanceof DoubleTag z)||!Double.isFinite(z.value())||(long)Math.floor(z.value()/16)!=at.z()
                ||!NO_GRAVITY.equals(f.get("NoGravity"))
                ||!(f.get("Item") instanceof CompoundTag stack)||!stack.children().keySet().equals(ORDINARY_STACK)
                ||!STONE_ID.equals(stack.children().get("id"))
                ||!(stack.children().get("count") instanceof IntTag count)||count.value()<1||count.value()>64
                ||!(f.get("Health") instanceof ShortTag health)||health.value()<1||health.value()>5
                ||!(f.get("Age") instanceof ShortTag age)||age.value()<0||age.value()>=6000
                ||!(f.get("PickupDelay") instanceof ShortTag delay)||delay.value()<0
                ||f.containsKey("Motion")&&!zeroMotion(f.get("Motion"))
                ||f.containsKey("Rotation")&&!finiteRotation(f.get("Rotation"))
                ||f.containsKey("fall_distance")&&(!(f.get("fall_distance") instanceof DoubleTag fall)||fall.value()!=0)
                ||f.containsKey("OnGround")&&(!(f.get("OnGround") instanceof ByteTag ground)||(ground.value()!=0&&ground.value()!=1))
                ||f.containsKey("PortalCooldown")&&(!(f.get("PortalCooldown") instanceof IntTag portal)||portal.value()<0)
                ||f.containsKey("invulnerable_time")&&(!(f.get("invulnerable_time") instanceof IntTag invulnerable)||invulnerable.value()<=0))return null;
        return new StationaryStoneIdentity(uuid,pos);
    }
    private static boolean nonzeroUuid(IntArrayTag uuid){
        var words=uuid.value();return words.length==4&&(words[0]|words[1]|words[2]|words[3])!=0;
    }
    private static boolean zeroMotion(Tag tag){
        if(!(tag instanceof ListTag list)||list.elementType()!=6||list.elements().size()!=3)return false;
        for(var row:list.elements())if(!(row instanceof DoubleTag d)||d.value()!=0)return false;
        return true;
    }
    private static boolean finiteRotation(Tag tag){
        if(!(tag instanceof ListTag list)||list.elementType()!=5||list.elements().size()!=2)return false;
        for(var row:list.elements())if(!(row instanceof FloatTag f)||!Float.isFinite(f.value()))return false;
        return true;
    }

    private static void publishRegion(AnvilRegionFile region, List<Map.Entry<ChunkPos,Publication>> edits, int timestamp)
            throws IOException {
        var batch = new ArrayList<AnvilRegionFile.EncodedChunk>();
        for (var entry : edits) {
            var edit = entry.getValue();
            if (edit.clear() == null) {
                batch.add(new AnvilRegionFile.EncodedChunk(entry.getKey(), edit.payload()));
                continue;
            }
            // A clear goes between region batches, so later chunks may use its released sectors.
            if (!batch.isEmpty()) {
                region.writePreflightBatch(batch, AnvilCompression.DEFLATE, timestamp);
                batch.clear();
            }
            var clear=edit.clear();
            if(clear.external())region.clearExternalPreflight(entry.getKey(),clear.record(),timestamp);
            else region.clearInlinePreflight(entry.getKey(),clear.record(),timestamp);
        }
        if (!batch.isEmpty()) region.writePreflightBatch(batch, AnvilCompression.DEFLATE, timestamp);
    }
}
