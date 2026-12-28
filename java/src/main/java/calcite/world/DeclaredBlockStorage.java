package calcite.world;

import calcite.plugin.CalciteV1Registry;
import calcite.runtime.TicketedStockChunks;
import java.util.concurrent.atomic.AtomicBoolean;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Exclusive, cold physical Anvil owner for an exact authorized declared-block epoch.
 * Passive, stone-equivalent declarations only. No live world, guest, client or generation owner. */
public final class DeclaredBlockStorage implements AutoCloseable {
    static final String MARKER="calcite-java-declared-block-epoch.txt";
    private static final Set<String> BASE_FIELDS=Set.of("template","properties","default","turned","left_right","front_back");
    private static final Set<String> STATE_FIELDS=Set.of("properties","default");
    private static final int MAX_MARKER=512;
    private final SavedWorldStart world;
    private final CalciteV1Registry.BlockLease lease;
    private final CalciteV1Registry.BlockSnapshot snapshot;
    private final Path root,region;
    private final SavedChunkFeed.Dimension bounds;
    private final GeneratedBlockRegistry registry;
    private final int stockStates,stone;
    private final byte[] epochMarker;
    private boolean closed;
    private TicketedColumn ticketed;

    DeclaredBlockStorage(SavedWorldStart world,CalciteV1Registry.BlockLease lease,Path root,Path region,
                         SavedChunkFeed.Dimension bounds)throws IOException{
        this.world=world;this.lease=lease;this.root=root;this.region=region;this.bounds=bounds;
        snapshot=lease.snapshot();registry=snapshot.facts().registry();
        stockStates=VanillaWorldRegistries.v26_4_1().blockStates().size();
        stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        verifyPassive();epochMarker=marker(snapshot);bindMarker(root,epochMarker);
    }
    static boolean markerPresent(Path root){return !Files.notExists(root.resolve(MARKER),NOFOLLOW_LINKS);}
    private static MessageDigest sha(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}}
    private static String hash(byte[] bytes){return HexFormat.of().formatHex(sha().digest(bytes));}
    private static void field(MessageDigest digest,byte[] bytes){digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());digest.update(bytes);}
    private static void field(MessageDigest digest,String value){field(digest,value.getBytes(StandardCharsets.UTF_8));}
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag compound){
            var ordered=new TreeMap<String,Tag>();compound.children().forEach((key,value)->ordered.put(key,canonical(value)));
            return new CompoundTag(ordered);
        }
        if(tag instanceof ListTag list)return new ListTag(list.elementType(),list.elements().stream().map(DeclaredBlockStorage::canonical).toList());
        return tag;
    }
    private static byte[] marker(CalciteV1Registry.BlockSnapshot snapshot)throws IOException{
        var digest=sha();
        for(var entry:snapshot.entries()){
            field(digest,entry.name());field(digest,entry.plugin());field(digest,Long.toUnsignedString(entry.handle()));
            field(digest,NbtCodec.writeNetwork(canonical(entry.definition())));
            digest.update((byte)(entry.states().isPresent()?1:0));
            if(entry.states().isPresent())field(digest,NbtCodec.writeNetwork(canonical(entry.states().orElseThrow())));
            field(digest,Integer.toString(entry.firstState()));field(digest,Integer.toString(entry.stateCount()));
        }
        return ("calcite java declared block epoch\nformat=1\nnumbering="+snapshot.numberingSha256()
                +"\ndescriptors="+HexFormat.of().formatHex(digest.digest())+"\nrealm=minecraft:overworld\n").getBytes(StandardCharsets.US_ASCII);
    }
    private static byte[] readMarker(Path root)throws IOException{
        var file=root.resolve(MARKER);
        try{
            if(!Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())throw new IOException("declared-block epoch marker is not a regular file");
        }catch(NoSuchFileException absent){return null;}
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){
            var bytes=in.readNBytes(MAX_MARKER+1);if(bytes.length>MAX_MARKER)throw new IOException("declared-block epoch marker exceeds bound");return bytes;
        }
    }
    private static void bindMarker(Path root,byte[] expected)throws IOException{
        byte[] found=readMarker(root);
        if(found!=null){if(!Arrays.equals(found,expected))throw new IOException("declared block epoch differs from saved physical owner");return;}
        var tmp=Files.createTempFile(root,".calcite-declared-epoch-",".tmp");
        try{
            try(var file=FileChannel.open(tmp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                var bytes=ByteBuffer.wrap(expected);while(bytes.hasRemaining())file.write(bytes);file.force(true);
            }
            if(readMarker(root)!=null)throw new IOException("declared-block epoch marker appeared during publication");
            Files.move(tmp,root.resolve(MARKER),StandardCopyOption.ATOMIC_MOVE);
            RescueFilesystem.syncDirectory(root);
            if(!Arrays.equals(readMarker(root),expected))throw new IOException("declared-block epoch marker changed after publication");
        }finally{Files.deleteIfExists(tmp);}
    }
    private void verifyPassive()throws IOException{
        if(snapshot.entries().isEmpty()||registry.names().size()<=stockStates||!registry.hasStockPrefix())throw new IOException("no declared stock-prefix registry");
        if(!snapshot.facts().blockItems().isEmpty()||!snapshot.facts().blockEntities().isEmpty()
                ||snapshot.facts().callbacks().values().stream().anyMatch(flags->flags!=0))throw new IOException("declared blocks have unbound item, entity or callback owners");
        for(var descriptor:snapshot.entries()){
            var fields=descriptor.definition().children();
            if(!BASE_FIELDS.containsAll(fields.keySet())||descriptor.states().isPresent()&&!STATE_FIELDS.containsAll(descriptor.states().orElseThrow().children().keySet()))
                throw new IOException("declared block contains non-passive facts: "+descriptor.name());
            if(fields.containsKey("template")&&(!(fields.get("template") instanceof StringTag value)||!Set.of("stone","minecraft:stone").contains(value.value())))
                throw new IOException("declared block is not passive stone: "+descriptor.name());
        }
        var stock=ChunkProperties.vanilla26_4_1();var typeFacts=registry.properties();var stockLight=LightStates.vanilla26_4_1();var light=registry.lighting();
        for(int state=stockStates;state<registry.names().size();state++){
            if(snapshot.facts().template(state)!=stone||snapshot.facts().shown(state)!=stone
                    ||typeFacts.air(state)!=stock.air(stone)||typeFacts.ticking(state)!=stock.ticking(stone)
                    ||typeFacts.fluid(state)!=stock.fluid(stone)||typeFacts.tickingFluid(state)!=stock.tickingFluid(stone)
                    ||light.properties(state)!=stockLight.properties(stone)||light.usesShape(state)!=stockLight.usesShape(stone))
                throw new IOException("declared block state differs from passive stock stone");
            for(var height:WorldChunk.Heightmap.values())if(typeFacts.height(state,height.mask())!=stock.height(stone,height.mask()))
                throw new IOException("declared block state height differs from stone");
            var shape=registry.shapeOverride(state);
            if(shape!=null&&(shape.collision()!=null||shape.sturdy()!=null||shape.legacySolid()!=null))throw new IOException("unbound declared block shape");
        }
    }
    private void active()throws IOException{
        if(closed)throw new IOException("declared-block storage closed");
        world.checkDeclaredStorage(this);
        try{if(lease.snapshot()!=snapshot)throw new IOException("declared block epoch changed");}
        catch(IllegalStateException revoked){throw new IOException("declared block epoch retired",revoked);}
        if(!Arrays.equals(epochMarker,readMarker(root)))throw new IOException("declared-block storage marker changed");
    }
    boolean closed(){return closed;}
    @Override public void close(){if(closed)return;if(ticketed!=null)throw new IllegalStateException("ticketed declared owner still active");lease.close();closed=true;}

    /** Exclusive lease transfer to the actual stock FULL ticket owner. The
     * worker only reads immutable physical input; all authorization and writes
     * remain on the registry owner thread. The fixed-ID runtime sees precisely
     * the proved stone projection; its physical identity is retained here. */
    public TicketedColumn openTicketedColumn(ChunkPos at)throws IOException{
        active();Objects.requireNonNull(at);
        if(ticketed!=null)throw new IOException("declared ticketed owner occupied");
        position(Math.multiplyExact(at.x(),16),bounds.minY(),Math.multiplyExact(at.z(),16));
        return ticketed=new TicketedColumn(at);
    }
    private ChunkNbtDocument stockProjection(ChunkNbtDocument document)throws IOException{
        var vanilla=VanillaWorldRegistries.v26_4_1().blockStates();
        var projected=document;
        for(var section:document.sections()){
            var found=section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.names());
            if(found.isEmpty())continue;
            var typed=found.orElseThrow();
            if(typed.counts().stream().noneMatch(c->c.value()>=stockStates))continue;
            var shadow=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,vanilla.size(),
                    typed.get(0)>=stockStates?stone:typed.get(0));
            for(int index=0;index<typed.entries();index++){
                int state=typed.get(index);shadow.set(index,state>=stockStates?stone:state);
            }
            projected=projected.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,vanilla,shadow));
        }
        return projected;
    }
    public final class TicketedColumn implements TicketedStockChunks.Storage,AutoCloseable {
        private final ChunkPos at;
        private final Thread owner=Thread.currentThread();
        private volatile boolean retired;
        private Read physical;
        private ChunkNbtDocument shadow;
        private TicketedColumn(ChunkPos at){this.at=at;}
        public SavedChunkFeed.Dimension bounds(){return bounds;}
        public record PreviewInfo(LevelData metadata,SavedWorldStart.Realm realm,
                calcite.wire.PlayLevelInfoPackets.Border border,calcite.wire.PlayLevelInfoPackets.Time time,
                calcite.wire.PlayLevelInfoPackets.Spawn spawn){}
        /** Existing saved metadata under the same physical owner. No ordinary
         * player lease, position migration, clock save, or world registry change. */
        public PreviewInfo previewInfo(calcite.wire.PinnedVanillaRegistrySnapshot snapshot)throws IOException{
            checkOwner();
            if(!snapshot.pristineVerifiedExport())throw new IOException("declared preview requires pristine pinned stock registry");
            var realm=world.realms().stream().filter(r->r.name().equals("minecraft:overworld")).findFirst().orElseThrow();
            if(snapshot.networkId("minecraft:dimension_type",realm.type()).isEmpty())throw new IOException("missing stock dimension");
            return new PreviewInfo(world.metadata(),realm,world.border(realm.name()),world.time(snapshot),world.worldSpawn());
        }

        public void checkOwner()throws IOException{
            active();if(retired||ticketed!=this)throw new IOException("retired declared ticketed owner");
        }
        @Override public synchronized Optional<FreshStockLighting.Full> load(ChunkPos wanted)throws IOException{
            if(retired||!at.equals(wanted))throw new IOException("declared ticket escaped its owned FULL column");
            // BlockLease.snapshot is intentionally owner-thread only. Worker
            // results are detached; the owner rechecks authorization before use.
            if(!Arrays.equals(epochMarker,readMarker(root)))throw new IOException("declared epoch marker changed");
            try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){
                var loaded=read(file,at);
                var projected=stockProjection(loaded.document());
                var decoded=SavedChunkFeed.decodeStock(projected,bounds);
                physical=loaded;shadow=projected;
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),
                        SavedChunkTicks.stockOwner().read(at,projected.tag()),projected));
            }
        }
        @Override public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos wanted,
                FreshStockLighting.Generated generated,AtomicBoolean permit)throws IOException{
            throw new IOException("declared ticketed owner cannot generate terrain");
        }
        /** A currently held Level document is the only route to the typed
         * state. Revalidate the before-image on disk, not merely the client ID. */
        private Read current(ChunkNbtDocument held)throws IOException{
            checkOwner();
            if(physical==null||shadow==null||held!=shadow&&!held.tag().equals(shadow.tag()))
                throw new IOException("declared ticket document is stale");
            try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){
                var now=read(file,at);
                if(now.timestamp()!=physical.timestamp()||!Arrays.equals(now.inline(),physical.inline()))
                    throw new IOException("declared physical ticket before-image changed");
                return now;
            }
        }
        public synchronized void verifyHeld(ChunkNbtDocument held)throws IOException{current(held);}
        public synchronized int typedState(ChunkNbtDocument held,int x,int y,int z)throws IOException{
            if(!position(x,y,z).equals(at))throw new IOException("declared cell outside ticket");
            var now=current(held);
            var value=now.document().section(y>>4).flatMap(section->section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()));
            return value.isEmpty()?0:value.orElseThrow().get(x&15,y&15,z&15);
        }
        public synchronized Cell readCell(ChunkNbtDocument held,int x,int y,int z)throws IOException{
            if(!position(x,y,z).equals(at))throw new IOException("declared cell outside ticket");
            return receipt(current(held),x,y,z);
        }
        public synchronized Cell replace(ChunkNbtDocument held,Cell expected,Tag named)throws IOException{
            current(held);
            if(expected==null||!position(expected.x,expected.y,expected.z).equals(at))
                throw new IOException("declared replacement outside ticket");
            var result=replaceOwned(expected,named,shadow);
            try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){
                physical=read(file,at);
                if(!stockProjection(physical.document()).tag().equals(shadow.tag()))
                    throw new IOException("stock shadow differs after ticketed commit");
            }catch(IOException|RuntimeException failure){
                throw world.declaredTerrainUncertain(DeclaredBlockStorage.this,failure);
            }
            return result;
        }
        /** Generic edits are not admitted yet: drops/callbacks etc. still use
         * fixed stock IDs. Only the local passive substitution above is valid. */
        @Override public void save(ChunkPos wanted,ChunkNbtDocument expected,
                ChunkNbtDocument updated,AtomicBoolean permit)throws IOException{
            throw new IOException("declared ticketed owner cannot perform generic stock edits");
        }
        @Override public synchronized void close(){
            if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign declared ticket owner thread");
            if(retired)return;
            if(ticketed!=this)throw new IllegalStateException("foreign declared ticketed owner");
            retired=true;physical=null;shadow=null;ticketed=null;
        }
    }

    /** Opaque current-cell receipt tied to the exact source record, not a raw runtime ID. */
    public static final class Cell {
        private final DeclaredBlockStorage owner;
        private final int x,y,z,timestamp;
        private final String source;
        private final Tag state;
        private boolean used;
        private Cell(DeclaredBlockStorage owner,int x,int y,int z,int timestamp,String source,Tag state){
            this.owner=owner;this.x=x;this.y=y;this.z=z;this.timestamp=timestamp;this.source=source;this.state=state;
        }
        public Tag state(){return state;}
        public String physicalSha256(){return source;}
    }
    private record Read(ChunkNbtDocument document,byte[] inline,byte[] nbt,AnvilCompression codec,int timestamp){}
    private ChunkPos position(int x,int y,int z)throws IOException{
        if(x< -29_999_984||x>=29_999_984||z< -29_999_984||z>=29_999_984||y<bounds.minY()||y>=bounds.maxY())throw new IOException("cell outside owned stock dimension");
        return new ChunkPos(x>>4,z>>4);
    }
    private Read read(AnvilRegionFile file,ChunkPos at)throws IOException{
        byte[] inline=file.readInlineRecord(at).orElseThrow(()->new IOException("declared storage requires an existing inline FULL chunk"));
        var codec=AnvilCompression.fromId(Byte.toUnsignedInt(inline[4]));
        var nbt=codec.decompress(Arrays.copyOfRange(inline,5,inline.length));
        var document=ChunkNbtDocument.read(nbt);
        var fields=document.tag().children();
        if(!document.position().equals(at)||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(fields.get("DataVersion"))
                ||document.status().filter(s->s.equals("full")||s.equals("minecraft:full")).isEmpty()
                ||!new ByteTag((byte)1).equals(fields.get("isLightOn"))||!new IntTag(bounds.minSection()).equals(fields.get("yPos")))
            throw new IOException("declared storage requires current lit FULL chunk with exact dimension bounds");
        // No unbound block entities, scheduled block/fluid work or unfinished postprocessing.
        for(String name:List.of("block_entities","block_ticks","fluid_ticks","PostProcessing","post_processing"))
            if(!emptyWork(fields.get(name)))throw new IOException("declared storage cannot own pending "+name);
        var seen=new HashSet<Integer>();
        try{
            for(var section:document.sections()){
                if(!seen.add(section.y())||section.y()<bounds.minSection()-1||section.y()>bounds.minSection()+bounds.sections())
                    throw new IllegalArgumentException("duplicate or out-of-range section");
                section.validatePalette(RuntimePalette.Kind.BLOCK_STATES,registry.names());
                section.validatePalette(RuntimePalette.Kind.BIOMES,VanillaWorldRegistries.v26_4_1().biomes());
                section.validatePalette(RuntimePalette.Kind.NOISE_BIOMES,VanillaWorldRegistries.v26_4_1().biomes());
                section.light(true);section.light(false);
                var palette=section.tag().children().get("block_states");
                if(palette instanceof CompoundTag states&&states.children().get("palette") instanceof ListTag names){
                    if(section.y()<bounds.minSection()||section.y()>=bounds.minSection()+bounds.sections())throw new IllegalArgumentException("block palette outside world bounds");
                    for(Tag entry:names.elements()){
                        Tag value=entry instanceof CompoundTag wrapped&&wrapped.children().size()==1&&wrapped.children().containsKey("")?wrapped.children().get(""):entry;
                        int id=registry.names().decode(value);
                        if(!registry.names().encode(id).equals(value))throw new IllegalArgumentException("noncanonical saved state name");
                    }
                }
            }
        }catch(IllegalArgumentException malformed){throw new IOException("invalid declared chunk section",malformed);}
        return new Read(document,inline,nbt,codec,file.timestamp(at));
    }
    private static boolean emptyWork(Tag tag){
        return tag==null||tag instanceof ListTag list&&list.elements().stream().allMatch(DeclaredBlockStorage::emptyWork);
    }
    private RuntimePalette palette(ChunkNbtDocument document,int y)throws IOException{
        var section=document.section(y>>4).orElseThrow(()->new IOException("declared edit requires existing section"));
        return section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()).orElseThrow(()->new IOException("declared edit requires existing block palette"));
    }
    private boolean passive(int state){return state==stone||state>=stockStates&&state<registry.names().size();}
    private Cell receipt(Read read,int x,int y,int z)throws IOException{
        int state=palette(read.document,y).get(x&15,y&15,z&15);
        if(!passive(state))throw new IOException("cell isn't passive stone or an approved declared state");
        return new Cell(this,x,y,z,read.timestamp,hash(read.inline),registry.names().encode(state));
    }
    public Cell readCell(int x,int y,int z)throws IOException{
        active();if(ticketed!=null)throw new IOException("read through current declared ticket owner");var at=position(x,y,z);
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return receipt(read(file,at),x,y,z);}
    }
    /** Only stone-equivalent state substitutions; existing light, heightmaps,
     * untouched sections and sidecars remain byte-for-byte data-equivalent. */
    public Cell replace(Cell expected,Tag namedState)throws IOException{
        active();if(ticketed!=null)throw new IOException("replace through current declared ticket owner");
        return replaceOwned(expected,namedState,null);
    }
    private Cell replaceOwned(Cell expected,Tag namedState,ChunkNbtDocument expectedShadow)throws IOException{
        active();if(expected==null||expected.owner!=this||expected.used)throw new IOException("stale or foreign declared cell receipt");
        int target;
        try{target=registry.names().decode(namedState);}
        catch(IllegalArgumentException invalid){throw new IOException("unknown declared state",invalid);}
        if(!passive(target)||!registry.names().encode(target).equals(namedState))throw new IOException("not a canonical approved declared state or stone");
        var at=position(expected.x,expected.y,expected.z);boolean publishing=false;
        try(var file=AnvilRegionFile.openExistingDurable(region,at.regionX(),at.regionZ())){
            var current=read(file,at);var actual=receipt(current,expected.x,expected.y,expected.z);
            if(!expected.source.equals(actual.source)||expected.timestamp!=actual.timestamp||!expected.state.equals(actual.state))throw new IOException("declared chunk changed since receipt");
            if(actual.state.equals(namedState)){expected.used=true;return actual;}
            var section=current.document.section(expected.y>>4).orElseThrow();var palette=palette(current.document,expected.y);
            palette.set(expected.x&15,expected.y&15,expected.z&15,target);
            var updated=current.document.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.names(),palette));
            if(expectedShadow!=null&&!stockProjection(updated).tag().equals(expectedShadow.tag()))
                throw new IOException("declared replacement would change the held stock shadow");
            byte[] bytes=updated.bytes(),packed=current.codec.compress(bytes);
            if(packed.length+5>255L*4096)throw new IOException("declared edit would leave bounded inline Anvil ownership");
            file.checkEncodedReplacePreflight(at,packed.length,current.codec);
            active();publishing=true;
            file.writePreflightCompressed(at,packed,current.codec,(int)Instant.now().getEpochSecond());file.force();
            var written=read(file,at);
            if(!Arrays.equals(bytes,written.nbt))throw new IOException("declared Anvil readback differs");
            var result=receipt(written,expected.x,expected.y,expected.z);
            if(!result.state.equals(namedState))throw new IOException("declared state readback differs");
            expected.used=true;return result;
        }catch(IOException|RuntimeException failed){
            if(publishing)throw world.declaredTerrainUncertain(this,failed);
            if(failed instanceof IOException io)throw io;throw new IOException("declared block edit refused",failed);
        }
    }
}
