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
    private DeclaredCoupledIntent.RecoveryWitness pickupWitness;

    DeclaredBlockStorage(SavedWorldStart world,CalciteV1Registry.BlockLease lease,Path root,Path region,
                         SavedChunkFeed.Dimension bounds)throws IOException{
        this.world=world;this.lease=lease;this.root=root;this.region=region;this.bounds=bounds;
        snapshot=lease.snapshot();registry=snapshot.facts().registry();
        stockStates=VanillaWorldRegistries.v26_4_1().blockStates().size();
        stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        verifyPassive(snapshot);DeclaredCoupledIntent.refusePending(root);epochMarker=marker(snapshot);bindMarker(root,epochMarker);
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
    /** Called under the already acquired exclusive session lock, before
     * startup writes or constructing the pose-capable world owner. */
    static void checkStartupEpoch(Path root,CalciteV1Registry.BlockLease lease)throws IOException{
        var snapshot=lease.snapshot();verifyPassive(snapshot);
        var found=readMarker(root);
        if(found!=null&&!Arrays.equals(found,marker(snapshot)))throw new IOException("declared block startup epoch differs from saved physical owner");
    }
    static void abortUnpublishedSurvival(Path root,Path region,Path playerFolder,
            CalciteV1Registry.BlockLease lease)throws IOException{
        checkStartupEpoch(root,lease);
        if(!markerPresent(root))throw new IOException("coupled recovery requires declared physical epoch marker");
        DeclaredCoupledIntent.abortUnpublished(root,region,playerFolder,marker(lease.snapshot()));
    }
    static void rollForwardSurvival(Path root,Path region,Path playerFolder,
            CalciteV1Registry.BlockLease lease,int defaultMode,DeclaredCoupledIntent.RecoveryWitness witness)throws IOException{
        checkStartupEpoch(root,lease);
        if(!markerPresent(root))throw new IOException("coupled recovery requires declared physical epoch marker");
        var snapshot=lease.snapshot();
        DeclaredCoupledIntent.rollForward(root,region,playerFolder,marker(snapshot),snapshot,defaultMode,witness);
    }
    /** Replay only one exact ordinary air-to-consumed-item edit plus the
     * already prepared native light-only rows; custom typed states may not
     * change anywhere even if their stock representation is identical. */
    static void validateCoupledTerrain(DeclaredCoupledIntent.Receipt receipt,CalciteV1Registry.BlockSnapshot snapshot,String consumed)throws IOException{
        var registry=snapshot.facts().registry();var stock=VanillaWorldRegistries.v26_4_1().blockStates();
        int item=stock.decode(new StringTag(consumed));boolean breaking=receipt.drop()!=null;
        var family=receipt.family();
        int target=breaking?0:family!=null&&family.oriented()?family.placementState(receipt.placementFace()):item,source=breaking?item:0;var at=receipt.target();
        if(breaking&&!consumed.equals("minecraft:dirt")&&!DeclaredStockHarvest.supportedSource(consumed))throw new IOException("unsupported coupled break");
        var bounds=new SavedChunkFeed.Dimension(-64,24,true);
        if(target!=receipt.targetState()||at.y()<bounds.minY()||at.y()>=bounds.maxY()||
                Math.abs((long)at.x())>=29_999_984||Math.abs((long)at.z())>=29_999_984)
            throw new IOException("coupled terrain target does not match consumed item");
        var targetChunk=new ChunkPos(at.x()>>4,at.z()>>4);int changes=0;
        var targetPresent=false;
        for(var row:receipt.terrain()){
            if(Math.abs((long)row.at().x()-targetChunk.x())>1||Math.abs((long)row.at().z()-targetChunk.z())>1)throw new IOException("coupled terrain row outside owned 3x3 lighting halo");
            var raw=row.before();
            if(raw.length<6||ByteBuffer.wrap(raw).getInt()!=raw.length-4||Byte.toUnsignedInt(raw[4])!=row.codec())
                throw new IOException("coupled terrain before framing differs");
            var codec=AnvilCompression.fromId(row.codec());
            var before=ChunkNbtDocument.read(codec.decompress(Arrays.copyOfRange(raw,5,raw.length)));
            var after=ChunkNbtDocument.read(codec.decompress(row.after()));
            for(var doc:List.of(before,after)){
                var fields=doc.tag().children();
                if(!doc.position().equals(row.at())||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(fields.get("DataVersion"))
                        ||!new IntTag(bounds.minSection()).equals(fields.get("yPos"))||!lit(doc)
                        ||doc.status().filter(status->status.equals("full")||status.equals("minecraft:full")).isEmpty())
                    throw new IOException("coupled typed terrain image outside current lit FULL");
                for(String key:List.of("block_entities","block_ticks","fluid_ticks","PostProcessing","post_processing"))
                    if(!emptyWork(fields.get(key)))throw new IOException("coupled typed terrain contains unsupported work");
                // Existing typed feed validates all named states, bounds and light.
                for(var section:doc.sections()){
                    section.validatePalette(RuntimePalette.Kind.BLOCK_STATES,registry.names());
                    section.validatePalette(RuntimePalette.Kind.BIOMES,VanillaWorldRegistries.v26_4_1().biomes());
                }
                SavedChunkFeed.decodeStock(stockProjection(doc,registry),bounds);
            }
            var oldShadow=stockProjection(before,registry);var newShadow=stockProjection(after,registry);
            if(row.at().equals(targetChunk)){
                targetPresent=true;
                if(!SavedWorldWritePlan.ordinaryTerrainBody(oldShadow,newShadow,bounds))
                    throw new IOException("coupled target is not ordinary stock terrain edit");
            }else if(!SavedWorldWritePlan.ordinaryLightBody(oldShadow,newShadow,bounds))
                throw new IOException("coupled nontarget row is not light-only");
            for(int y=bounds.minSection();y<bounds.minSection()+bounds.sections();y++){
                var a=before.section(y).flatMap(section->section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()));
                var b=after.section(y).flatMap(section->section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()));
                if(Objects.equals(before.section(y).map(section->section.tag().children().get("block_states")),
                        after.section(y).map(section->section.tag().children().get("block_states"))))continue;
                for(int i=0;i<4096;i++){
                    int from=a.isEmpty()?0:a.orElseThrow().get(i),to=b.isEmpty()?0:b.orElseThrow().get(i);
                    if(from==to)continue;
                    int expected=((at.y()&15)<<8)|((at.z()&15)<<4)|(at.x()&15);
                    if(++changes!=1||!row.at().equals(targetChunk)||y!=at.y()>>4||i!=expected||(breaking&&family!=null?!family.matchesSource(from):from!=source)||to!=target)
                        throw new IOException("coupled receipt includes unexpected typed state mutation");
                }
            }
        }
        if(!targetPresent||changes!=1)throw new IOException("coupled receipt lacks exact single typed stock placement");
    }
    private static void verifyPassive(CalciteV1Registry.BlockSnapshot snapshot)throws IOException{
        var registry=snapshot.facts().registry();
        var stockNames=VanillaWorldRegistries.v26_4_1().blockStates();
        int stockStates=stockNames.size(),stone=stockNames.decode(new StringTag("minecraft:stone"));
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
    void checkStartupOwner()throws IOException{active();}
    boolean closed(){return closed;}
    @Override public void close(){if(closed)return;if(ticketed!=null)throw new IllegalStateException("ticketed declared owner still active");lease.close();closed=true;}

    void observeCoupledPickup(DeclaredCoupledIntent.RecoveryWitness witness)throws IOException{
        active();if(pickupWitness!=null)throw new IOException("coupled pickup witness already set");
        pickupWitness=Objects.requireNonNull(witness);
    }
    /** Exclusive lease transfer to the actual stock FULL ticket owner. The
     * worker only reads immutable physical input; all authorization and writes
     * remain on the registry owner thread. The fixed-ID runtime sees precisely
     * the proved stone projection; its physical identity is retained here. */
    public TicketedColumn openTicketedColumn(ChunkPos at)throws IOException{
        return openTicketedColumns(Set.of(at));
    }
    /** Fixed local owned footprint; the entire requested physical FULL/halo
     * set belongs to this exact exclusive epoch, never a remote request. */
    public TicketedColumn openTicketedColumns(Set<ChunkPos> columns)throws IOException{
        active();var positions=Set.copyOf(columns);
        if(ticketed!=null||positions.isEmpty()||positions.size()>25)throw new IOException("declared ticketed owner occupied or footprint exceeds bound");
        for(var at:positions)position(Math.multiplyExact(at.x(),16),bounds.minY(),Math.multiplyExact(at.z(),16));
        return ticketed=new TicketedColumn(positions);
    }
    private ChunkNbtDocument stockProjection(ChunkNbtDocument document)throws IOException{return stockProjection(document,registry);}
    private static ChunkNbtDocument stockProjection(ChunkNbtDocument document,GeneratedBlockRegistry registry)throws IOException{
        var vanilla=VanillaWorldRegistries.v26_4_1().blockStates();
        int stockStates=vanilla.size(),stone=vanilla.decode(new StringTag("minecraft:stone"));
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
        private final Set<ChunkPos> positions;
        private final Thread owner=Thread.currentThread();
        private volatile boolean retired;
        private record Body(Read physical,ChunkNbtDocument shadow){}
        private final Map<ChunkPos,Body> bodies=new HashMap<>();
        private final StockChunkBlockView recipient;
        private OrdinaryEdit edit;
        private TicketedColumn(Set<ChunkPos> positions){
            this.positions=positions;var approved=new LinkedHashMap<Tag,Integer>();
            for(int state=stockStates;state<registry.names().size();state++)approved.put(registry.names().encode(state),stone);
            recipient=StockChunkBlockView.ofApprovedDeclarations(snapshot.facts(),approved);
        }
        public SavedChunkFeed.Dimension bounds(){return bounds;}
        public ItemEntityAnvil coupledDropStorage()throws IOException{
            checkOwner();DeclaredCoupledIntent.refusePending(root);
            if(!world.stockGameRules().flag("block_drops"))throw new IOException("coupled dirt break requires block drops enabled");
            var folder=region.getParent().resolve("entities");
            if(!Files.isDirectory(folder,NOFOLLOW_LINKS))throw new IOException("coupled break requires existing entity directory");
            return ItemEntityAnvil.coupledReader(folder);
        }
        public calcite.runtime.RegionCounters.Seeds coupledDropSeeds()throws IOException{
            checkOwner();return world.declaredConstructorSeeds(DeclaredBlockStorage.this);
        }
        public calcite.runtime.PlayerStatisticsFiles.CoupledMined coupledMined(UUID player)throws IOException{
            checkOwner();return new calcite.runtime.PlayerStatisticsFiles(root).prepareCoupledMined(player);
        }
        public calcite.runtime.PlayerStatisticsFiles.CoupledMined coupledMinedStone(UUID player,boolean broken)throws IOException{
            checkOwner();return new calcite.runtime.PlayerStatisticsFiles(root).prepareCoupledWoodPickaxeMine(player,broken);
        }
        public calcite.runtime.PlayerStatisticsFiles.CoupledMined coupledPickedDirt(UUID player)throws IOException{
            checkOwner();return new calcite.runtime.PlayerStatisticsFiles(root).prepareCoupledPickedDirt(player);
        }
        public calcite.runtime.PlayerStatisticsFiles.CoupledMined coupledPickedCobble(UUID player)throws IOException{
            checkOwner();return new calcite.runtime.PlayerStatisticsFiles(root).prepareCoupledPickedCobble(player);
        }
        public calcite.runtime.PlayerStatisticsFiles.CoupledMined coupledUsedCobble(UUID player)throws IOException{
            checkOwner();return new calcite.runtime.PlayerStatisticsFiles(root).prepareCoupledUsedCobble(player);
        }
        public calcite.runtime.PlayerStatisticsFiles.CoupledMined coupledHarvestMine(UUID player,boolean broken,DeclaredStockHarvest family)throws IOException{
            checkOwner();return new calcite.runtime.PlayerStatisticsFiles(root).prepareCoupledHarvestMine(player,broken,family);
        }
        public calcite.runtime.PlayerStatisticsFiles.CoupledMined coupledHarvestItem(UUID player,DeclaredStockHarvest family,boolean placing)throws IOException{
            checkOwner();return new calcite.runtime.PlayerStatisticsFiles(root).prepareCoupledHarvestItem(player,family,placing);
        }
        /** Actual held sole item removal and player/statistic publication.
         * No terrain or other entity family is writable by this operation. */
        public synchronized void publishCoupledPickup(calcite.runtime.PlayerSaveFiles.CoupledImages player,
                ItemEntityAnvil.CoupledPickup pickup,calcite.runtime.PlayerStatisticsFiles.CoupledMined statistic)throws IOException{
            publishCoupledPickup(player,pickup,statistic,null);
        }
        public synchronized void publishCoupledPickup(calcite.runtime.PlayerSaveFiles.CoupledImages player,
                ItemEntityAnvil.CoupledPickup pickup,calcite.runtime.PlayerStatisticsFiles.CoupledMined statistic,DeclaredStockHarvest family)throws IOException{
            checkOwner();DeclaredCoupledIntent.refusePending(root);
            if(edit!=null||!positions.contains(pickup.at()))throw new IOException("coupled pickup outside held owner");
            var body=bodies.get(pickup.at());
            if(body==null)throw new IOException("coupled pickup lost FULL");current(body.shadow);
            var readers=calcite.runtime.PlayerSaveFiles.readOnly(root.resolve("players/data"));
            readers.verifyUnpublishedCoupled(player);
            String item=ItemEntityAnvil.validateCoupledPickup(pickup);
            readers.validateCoupledHarvestPickup(player,world.metadata().gameType(),item);
            if(family!=null){
                if(!item.equals(family.item()))throw new IOException("coupled pickup differs from admitted harvest family");
                calcite.runtime.PlayerStatisticsFiles.validateCoupledHarvestItem(player.player(),statistic,family,false);
            }else calcite.runtime.PlayerStatisticsFiles.validateCoupledPickedHarvest(player.player(),statistic,item);
            var entities=new ItemEntityAnvil(region.getParent().resolve("entities"));
            var stats=new calcite.runtime.PlayerStatisticsFiles(root);
            if(entities.pickupPhase(pickup)!=ItemEntityAnvil.DropPhase.BEFORE||
                    stats.coupledMinedPhase(player.player(),statistic)!=calcite.runtime.PlayerStatisticsFiles.MinedPhase.BEFORE)
                throw new IOException("coupled pickup before-images changed");
            entities.preflightCoupledPickup(pickup);stats.preflightCoupledMined(player.player(),statistic);
            var receipt=new DeclaredCoupledIntent.Receipt(epochMarker,player,
                    new BlockPos((int)Math.floor(pickup.x()),(int)Math.floor(pickup.y()),(int)Math.floor(pickup.z())),0,
                    List.of(),null,statistic,pickup,false,family!=null||item.equals("minecraft:cobblestone"),false,family);
            try{
                DeclaredCoupledIntent.stage(root,receipt);
                var witness=pickupWitness;pickupWitness=null;
                DeclaredCoupledIntent.rollForward(root,region,root.resolve("players/data"),epochMarker,snapshot,world.metadata().gameType(),witness==null?ignored->{}:witness);
            }catch(IOException|RuntimeException failure){
                throw world.declaredPickupUncertain(DeclaredBlockStorage.this,failure);
            }
        }
        public record PreviewInfo(LevelData metadata,SavedWorldStart.Realm realm,
                calcite.wire.PlayLevelInfoPackets.Border border,calcite.wire.PlayLevelInfoPackets.Time time,
                calcite.wire.PlayLevelInfoPackets.Spawn spawn){}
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
        public final class PoseCut {
            private final Body body;
            private PoseCut(Body body){this.body=body;}
        }
        public synchronized PoseCut capturePoseCut(ChunkNbtDocument held)throws IOException{return new PoseCut(current(held));}
        public synchronized void verifyPoseCut(ChunkNbtDocument held,PoseCut cut)throws IOException{
            if(cut==null||current(held)!=cut.body)throw new IOException("declared pose's physical FULL receipt was replaced");
        }
        public calcite.game.BlockRaycast.Border poseBorder()throws IOException{
            checkOwner();return world.liveBorder("minecraft:overworld").bounds();
        }
        public void checkPoseOwner(DeclaredBlockStorage expected,double x,double z)throws IOException{
            checkOwner();
            if(expected!=DeclaredBlockStorage.this||world.liveBorder("minecraft:overworld").distance(x,z)<1)
                throw new IOException("declared pose belongs to another epoch or outside world border");
        }

        private boolean samePhysical(Read a,Read b){return a.timestamp()==b.timestamp()&&Arrays.equals(a.inline(),b.inline());}
        @Override public synchronized Optional<FreshStockLighting.Full> load(ChunkPos wanted)throws IOException{
            if(retired||!positions.contains(wanted))throw new IOException("declared ticket escaped its owned FULL footprint");
            // Detached read workers never call the coordinator-confined BlockLease.
            if(!Arrays.equals(epochMarker,readMarker(root)))throw new IOException("declared epoch marker changed");
            try(var file=AnvilRegionFile.openReadOnly(region,wanted.regionX(),wanted.regionZ())){
                var loaded=read(file,wanted,true);var before=bodies.get(wanted);
                if(before!=null&&!samePhysical(before.physical,loaded))throw new IOException("declared FULL changed after prior receipt");
                var projected=before==null?stockProjection(loaded.document()):before.shadow;
                var decoded=lit(projected)?SavedChunkFeed.decodeStock(projected,bounds):SavedChunkFeed.decodeStockForLighting(projected,bounds);
                if(before==null)bodies.put(wanted,new Body(loaded,projected));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),
                        SavedChunkTicks.stockOwner().read(wanted,projected.tag()),projected));
            }
        }
        @Override public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos wanted,
                FreshStockLighting.Generated generated,AtomicBoolean permit)throws IOException{
            throw new IOException("declared ticketed owner cannot generate terrain");
        }
        private Body current(ChunkNbtDocument held)throws IOException{
            checkOwner();if(held==null)throw new IOException("missing declared held document");
            var at=held.position();var body=bodies.get(at);
            if(body==null||held!=body.shadow&&!held.tag().equals(body.shadow.tag()))
                throw new IOException("declared ticket document is stale");
            try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){
                var now=read(file,at,true);
                if(!samePhysical(body.physical,now))throw new IOException("declared physical ticket before-image changed");
                return body;
            }
        }
        public synchronized void verifyHeld(ChunkNbtDocument held)throws IOException{current(held);}
        /** The physics shadow may compact equivalent states, unlike native
         * ClientIds. Use the existing typed stock recipient mapper for wire
         * palettes and retain the actual live light masks/heightmap publication. */
        public synchronized ChunkPacket projectHeld(ChunkNbtDocument held,ChunkPacket live)throws IOException{
            var body=current(held);
            if(!live.position().equals(held.position())||!lit(body.physical.document()))throw new IOException("declared recipient requires its lit FULL");
            var mapped=SavedChunkFeed.projectStoredStockDocument(body.physical.document(),bounds,recipient);
            if(!mapped.blockEntities().equals(live.blockEntities())||mapped.heightmaps().size()!=live.heightmaps().size())
                throw new IOException("declared physical/runtime packet shape differs");
            for(int i=0;i<mapped.heightmaps().size();i++)
                if(mapped.heightmaps().get(i).kind()!=live.heightmaps().get(i).kind()||
                        !Arrays.equals(mapped.heightmaps().get(i).words(),live.heightmaps().get(i).words()))
                    throw new IOException("declared physical/runtime heightmaps differ");
            return new ChunkPacket(live.position(),live.heightmaps(),mapped.sections(),live.blockEntities(),live.light());
        }

        public synchronized int typedState(ChunkNbtDocument held,int x,int y,int z)throws IOException{
            if(!position(x,y,z).equals(held.position()))throw new IOException("declared cell outside ticket");
            var now=current(held).physical;
            var value=now.document().section(y>>4).flatMap(section->section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()));
            return value.isEmpty()?0:value.orElseThrow().get(x&15,y&15,z&15);
        }
        public synchronized Cell readCell(ChunkNbtDocument held,int x,int y,int z)throws IOException{
            if(!position(x,y,z).equals(held.position()))throw new IOException("declared cell outside ticket");
            return receipt(current(held).physical,x,y,z);
        }
        public synchronized Cell replace(ChunkNbtDocument held,Cell expected,Tag named)throws IOException{
            DeclaredCoupledIntent.refusePending(root);
            var body=current(held);var at=held.position();
            if(edit!=null||expected==null||!position(expected.x,expected.y,expected.z).equals(at))
                throw new IOException("declared replacement outside ticket or pending edit");
            var result=replaceOwned(expected,named,body.shadow);
            try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){
                var physical=read(file,at);
                if(!stockProjection(physical.document()).tag().equals(body.shadow.tag()))
                    throw new IOException("stock shadow differs after ticketed commit");
                bodies.put(at,new Body(physical,body.shadow));
            }catch(IOException|RuntimeException failure){
                throw world.declaredTerrainUncertain(DeclaredBlockStorage.this,failure);
            }
            return result;
        }
        /** Only local, already-held ordinary stone/dirt cells. No declaration
         * mutation, item/drop/callback, block entity, tick or generation owner. */
        public final class OrdinaryEdit implements AutoCloseable {
            private final calcite.game.BlockPos pos;
            private final int before,after;
            private final boolean recoveredCobble;private final DeclaredStockHarvest family;private final calcite.game.PlayerBlockUse.Face placementFace;
            private boolean committed,closed;
            private DeclaredCoupledIntent.Receipt coupled;
            private final Set<ChunkPos> coupledSaved=new HashSet<>();
            private OrdinaryEdit(calcite.game.BlockPos pos,int before,int after,boolean recoveredCobble,DeclaredStockHarvest family,calcite.game.PlayerBlockUse.Face placementFace){
                this.pos=pos;this.before=before;this.after=after;this.recoveredCobble=recoveredCobble;this.family=family;this.placementFace=placementFace;
            }
            public void complete()throws IOException{
                checkOwner();if(edit!=this||!committed)throw new IOException("declared ordinary edit not physically committed");
                if(coupled!=null)throw new IOException("declared coupled edit still pending");
            }
            @Override public void close(){
                if(Thread.currentThread()!=owner||edit!=this||closed)throw new IllegalStateException("foreign declared ordinary edit");
                closed=true;edit=null;
            }
        }
        public synchronized OrdinaryEdit beginOrdinaryEdit(ChunkNbtDocument held,calcite.game.BlockPos pos,int target)throws IOException{
            return beginOrdinaryEdit(held,pos,target,false,null,null);
        }
        public synchronized OrdinaryEdit beginRecoveredCobblePlacement(ChunkNbtDocument held,calcite.game.BlockPos pos)throws IOException{
            int cobble=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:cobblestone"));
            return beginOrdinaryEdit(held,pos,cobble,true,DeclaredStockHarvest.STONE,null);
        }
        public synchronized OrdinaryEdit beginStockHarvest(ChunkNbtDocument held,calcite.game.BlockPos pos,DeclaredStockHarvest family)throws IOException{
            return beginOrdinaryEdit(held,pos,0,false,Objects.requireNonNull(family),null);
        }
        public synchronized OrdinaryEdit beginRecoveredHarvestPlacement(ChunkNbtDocument held,calcite.game.BlockPos pos,DeclaredStockHarvest family,
                calcite.game.PlayerBlockUse.Face face)throws IOException{
            Objects.requireNonNull(family);Objects.requireNonNull(face);
            return beginOrdinaryEdit(held,pos,family.placementState(face),true,family,family.oriented()?face:null);
        }
        private OrdinaryEdit beginOrdinaryEdit(ChunkNbtDocument held,calcite.game.BlockPos pos,int target,boolean recoveredCobble,DeclaredStockHarvest family,
                calcite.game.PlayerBlockUse.Face placementFace)throws IOException{
            checkOwner();DeclaredCoupledIntent.refusePending(root);if(edit!=null)throw new IOException("declared ordinary edit occupied");
            int old=typedState(held,pos.x(),pos.y(),pos.z());
            int dirt=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:dirt"));
            if(family!=null?(recoveredCobble?old!=0||target!=(family.oriented()?family.placementState(placementFace):family.placedState()):
                    !family.matchesSource(old)||target!=0):
                    old==target||old!=0&&old!=stone&&old!=dirt||target!=0&&target!=stone&&target!=dirt)
                throw new IOException("declared ordinary edit requires an actual vanilla air/stone/dirt cell");
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var adjacent=new ChunkPos(held.position().x()+dx,held.position().z()+dz);
                var body=bodies.get(adjacent);
                if(body==null||!lit(body.shadow))throw new IOException("declared ordinary edit requires held lit 3x3 halo");
                current(body.shadow);
            }
            return edit=new OrdinaryEdit(pos,old,target,recoveredCobble,family,placementFace);
        }
        private boolean exactOrdinaryDelta(ChunkNbtDocument before,ChunkNbtDocument after)throws IOException{
            var vanilla=VanillaWorldRegistries.v26_4_1().blockStates();
            if(edit==null||edit.committed||!before.position().equals(new ChunkPos(edit.pos.x()>>4,edit.pos.z()>>4))
                    ||!SavedWorldWritePlan.ordinaryTerrainBody(before,after,bounds))return false;
            int changes=0;
            for(int section=bounds.minSection();section<bounds.minSection()+bounds.sections();section++){
                var old=before.section(section);var next=after.section(section);
                if(Objects.equals(old.map(s->s.tag().children().get("block_states")),next.map(s->s.tag().children().get("block_states"))))continue;
                var a=old.flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,vanilla));
                var b=next.flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,vanilla));
                for(int i=0;i<4096;i++){
                    int from=a.isEmpty()?0:a.orElseThrow().get(i),to=b.isEmpty()?0:b.orElseThrow().get(i);
                    if(from==to)continue;
                    int offset=((edit.pos.y()&15)<<8)|((edit.pos.z()&15)<<4)|(edit.pos.x()&15);
                    if(++changes!=1||section!=edit.pos.y()>>4||i!=offset||from!=edit.before||to!=edit.after)return false;
                }
            }
            return changes==1;
        }
        /** Restore all frozen named cells to the actual updated ordinary
         * shadow. Untouched palettes remain their original physical tag,
         * not a rewritten approximation; changed stock cells cannot erase a declaration. */
        private ChunkNbtDocument reconstruct(Body body,ChunkNbtDocument updated)throws IOException{
            var vanilla=VanillaWorldRegistries.v26_4_1().blockStates();var result=updated;
            for(var section:body.physical.document().sections()){
                var from=section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.names());
                if(from.isEmpty()||from.orElseThrow().counts().stream().noneMatch(row->row.value()>=stockStates))continue;
                var typed=from.orElseThrow();var after=updated.section(section.y()).orElseThrow(()->new IOException("declared palette disappeared"));
                var stock=after.palette(RuntimePalette.Kind.BLOCK_STATES,vanilla).orElseThrow(()->new IOException("declared stock shadow palette disappeared"));
                var oldShadow=body.shadow.section(section.y()).orElseThrow();
                boolean unchanged=Objects.equals(oldShadow.tag().children().get("block_states"),after.tag().children().get("block_states"));
                RuntimePalette rebuilt=unchanged?null:new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.names().size(),stock.get(0));
                for(int i=0;i<4096;i++){
                    int state=typed.get(i),shown=stock.get(i);
                    if(state>=stockStates&&shown!=stone)throw new IOException("ordinary write would mutate a declared state");
                    if(rebuilt!=null)rebuilt.set(i,state>=stockStates?state:shown);
                }
                if(unchanged){
                    var fields=new LinkedHashMap<>(after.tag().children());fields.put("block_states",section.tag().children().get("block_states"));
                    result=result.withSection(new ChunkSectionNbt(new CompoundTag(fields)));
                }else result=result.withSection(after.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.names(),rebuilt));
            }
            if(!stockProjection(result).tag().equals(updated.tag()))throw new IOException("declared named reconstruction changed stock shadow");
            return result;
        }
        /** Stage the exact live editor's complete changed FULL set and the
         * ordinary selected-stack candidate before either storage family
         * publishes. This receipt does NOT authorize Survival gameplay yet;
         * an abandoned cut fences startup until proved entirely unpublished. */
        public synchronized int stageCoupledSurvival(List<LiveChunkEditor.Change> changes,
                calcite.runtime.PlayerSaveFiles.CoupledImages player)throws IOException{
            return stageCoupledSurvival(changes,player,null,null,false);
        }
        public synchronized int stageCoupledSurvivalBreak(List<LiveChunkEditor.Change> changes,
                calcite.runtime.PlayerSaveFiles.CoupledImages player,ItemEntityAnvil.CoupledDrop drop,
                calcite.runtime.PlayerStatisticsFiles.CoupledMined mined)throws IOException{
            return stageCoupledSurvival(changes,player,Objects.requireNonNull(drop),Objects.requireNonNull(mined),false);
        }
        public synchronized int stageRecoveredCobblePlacement(List<LiveChunkEditor.Change> changes,
                calcite.runtime.PlayerSaveFiles.CoupledImages player,calcite.runtime.PlayerStatisticsFiles.CoupledMined used)throws IOException{
            return stageCoupledSurvival(changes,player,null,Objects.requireNonNull(used),true);
        }
        private int stageCoupledSurvival(List<LiveChunkEditor.Change> changes,
                calcite.runtime.PlayerSaveFiles.CoupledImages player,ItemEntityAnvil.CoupledDrop drop,
                calcite.runtime.PlayerStatisticsFiles.CoupledMined mined,boolean cobblePlacement)throws IOException{
            checkOwner();DeclaredCoupledIntent.refusePending(root);
            if(edit==null||edit.committed||changes.isEmpty()||edit.recoveredCobble!=cobblePlacement||edit.family!=null&&!cobblePlacement&&drop==null)
                throw new IOException("coupled intent lacks exact live ordinary edit family");
            var rows=new ArrayList<DeclaredCoupledIntent.Row>();boolean target=false;
            int afterStamp=(int)Instant.now().getEpochSecond();
            var seen=new HashSet<ChunkPos>();
            for(var change:changes){
                var at=change.position();var owned=bodies.get(at);
                if(owned==null||!seen.add(at))throw new IOException("coupled intent lost exact FULL owner");
                var before=current(owned.shadow);var updated=change.document();
                if(!at.equals(updated.position())||!lit(updated))throw new IOException("coupled intent requires lit updated FULL");
                // Same normalization the actual TicketedStockLevel writer
                // would apply; the declared local clock is pinned at zero.
                var fields=new LinkedHashMap<>(updated.tag().children());
                fields.put("LastUpdate",new LongTag(0));fields.put("InhabitedTime",new LongTag(before.shadow.inhabitedTime()));
                updated=updated.withTag(new CompoundTag(fields));
                boolean ordinary=exactOrdinaryDelta(before.shadow,updated);
                if(ordinary){if(target)throw new IOException("coupled intent has duplicate placement");target=true;}
                else if(!SavedWorldWritePlan.ordinaryLightBody(before.shadow,updated,bounds))
                    throw new IOException("coupled intent has unrelated stock change");
                var named=reconstruct(before,updated);
                byte[] packed=before.physical.codec.compress(named.bytes());
                if(packed.length+5>255L*4096)throw new IOException("coupled intent exceeds inline Anvil ownership");
                try(var file=AnvilRegionFile.openExistingDurable(region,at.regionX(),at.regionZ())){
                    if(!samePhysical(before.physical,read(file,at,true)))throw new IOException("coupled physical before-image changed");
                    file.checkEncodedReplacePreflight(at,packed.length,before.physical.codec);
                }
                rows.add(new DeclaredCoupledIntent.Row(at,before.physical.timestamp(),afterStamp,before.physical.inline(),before.physical.codec.id(),packed));
            }
            if(!target)throw new IOException("coupled intent lacks actual stock target delta");
            checkOwner();calcite.runtime.PlayerSaveFiles.readOnly(root.resolve("players/data")).verifyUnpublishedCoupled(player);
            var pos=new BlockPos(edit.pos.x(),edit.pos.y(),edit.pos.z());
            var readers=calcite.runtime.PlayerSaveFiles.readOnly(root.resolve("players/data"));
            String block;
            var family=edit.family;
            if(cobblePlacement){
                if(family==null)throw new IOException("recovered placement lacks typed family");
                readers.validateRecoveredHarvestPlacement(player,world.metadata().gameType(),family);block=family.item();
            }else{
                block=drop==null?readers.validateCoupledConsumption(player,world.metadata().gameType()):readers.validateCoupledHarvest(player,world.metadata().gameType());
                if(family!=null){if(!block.equals("minecraft:stone"))throw new IOException("typed harvest lacks exact wooden pickaxe");block=family.source();}
            }
            boolean tool=drop!=null&&(family!=null||block.equals("minecraft:stone"));
            var receipt=new DeclaredCoupledIntent.Receipt(epochMarker,player,pos,edit.after,rows,drop,mined,null,tool,false,cobblePlacement,family,edit.placementFace);
            if(cobblePlacement){
                validateCoupledTerrain(receipt,snapshot,block);
                calcite.runtime.PlayerStatisticsFiles.validateCoupledHarvestItem(player.player(),mined,family,true);
                var stats=new calcite.runtime.PlayerStatisticsFiles(root);
                if(stats.coupledMinedPhase(player.player(),mined)!=calcite.runtime.PlayerStatisticsFiles.MinedPhase.BEFORE)
                    throw new IOException("recovered cobble used statistic before-image changed");
                stats.preflightCoupledMined(player.player(),mined);
            }else if(drop==null)validateCoupledTerrain(receipt,snapshot,block);
            else{
                validateCoupledTerrain(receipt,snapshot,block);
                ItemEntityAnvil.validateCoupledDrop(drop,pos,family!=null?family.item():block.equals("minecraft:stone")?"minecraft:cobblestone":"minecraft:dirt");
                if(family!=null)calcite.runtime.PlayerStatisticsFiles.validateCoupledHarvestMine(player.player(),mined,readers.coupledHarvestBreaksTool(player),family);
                else if(tool)calcite.runtime.PlayerStatisticsFiles.validateCoupledWoodPickaxeMine(player.player(),mined,readers.coupledHarvestBreaksTool(player));
                else calcite.runtime.PlayerStatisticsFiles.validateCoupledHarvest(player.player(),mined,block);
                var entities=new ItemEntityAnvil(region.getParent().resolve("entities"));
                if(entities.coupledPhase(drop)!=ItemEntityAnvil.DropPhase.BEFORE||
                        new calcite.runtime.PlayerStatisticsFiles(root).coupledMinedPhase(player.player(),mined)!=calcite.runtime.PlayerStatisticsFiles.MinedPhase.BEFORE)
                    throw new IOException("coupled break entity/statistics before-images changed");
                entities.preflightCoupledDrop(drop);
            }
            int length=DeclaredCoupledIntent.stage(root,receipt);edit.coupled=receipt;return length;
        }
        /** Same held edit that staged the journal must first publish every
         * exact FULL through the ticket owner. Only then may the player
         * pair roll forward and the journal retire. */
        public synchronized void completeCoupledSurvival()throws IOException{completeCoupledSurvival(null);}
        public synchronized void completeCoupledSurvivalBreak(ItemEntityAnvil.CoupledDrop exact)throws IOException{
            completeCoupledSurvival(Objects.requireNonNull(exact));
        }
        private void completeCoupledSurvival(ItemEntityAnvil.CoupledDrop exact)throws IOException{
            checkOwner();
            if(edit==null||edit.coupled==null||!edit.committed||edit.coupledSaved.size()!=edit.coupled.terrain().size())
                throw new IOException("coupled held FULL publications incomplete");
            var receipt=edit.coupled;
            if(receipt.drop()!=exact)throw new IOException("coupled live entity is not the exact held reservation");
            DeclaredCoupledIntent.verifyStaged(root,receipt);
            DeclaredCoupledIntent.rollForward(root,region,root.resolve("players/data"),epochMarker,snapshot,
                    world.metadata().gameType(),ignored->{});
            edit.coupled=null;
        }
        @Override public synchronized void save(ChunkPos wanted,ChunkNbtDocument expected,
                ChunkNbtDocument updated,AtomicBoolean permit)throws IOException{
            var coupled=edit==null?null:edit.coupled;
            if(edit!=null&&edit.family!=null&&(coupled==null||coupled.family()!=edit.family||
                    edit.recoveredCobble!=coupled.cobblePlacement()))
                throw new IOException("recovered cobble publication requires exact coupled journal");
            if(coupled==null)DeclaredCoupledIntent.refusePending(root);
            else DeclaredCoupledIntent.verifyStaged(root,coupled);
            var before=current(expected);
            if(!permit.get()||!wanted.equals(expected.position())||!wanted.equals(updated.position())||!lit(updated))
                throw new IOException("invalid declared ticket publication");
            // A genuine unlit FULL's halo may finish it. The same ordinary
            // light-only comparison applies after normalizing the lit bit.
            var base=expected;
            if(!lit(base)){
                var fields=new LinkedHashMap<>(base.tag().children());fields.put("isLightOn",new ByteTag((byte)1));base=base.withTag(new CompoundTag(fields));
            }
            boolean ordinary=exactOrdinaryDelta(expected,updated);
            if(!ordinary&&!SavedWorldWritePlan.ordinaryLightBody(base,updated,bounds))
                throw new IOException("declared ticket save is not an owned ordinary edit or light-only publication");
            var named=reconstruct(before,updated);byte[] bytes=named.bytes(),packed=before.physical.codec.compress(bytes);
            if(packed.length+5>255L*4096)throw new IOException("declared ticket save exceeds inline ownership");
            var row=coupled==null?null:coupled.terrain().stream().filter(r->r.at().equals(wanted)).findFirst()
                    .orElseThrow(()->new IOException("unplanned coupled FULL publication"));
            if(row!=null&&(edit.coupledSaved.contains(wanted)||row.timestamp()!=before.physical.timestamp()
                    ||!Arrays.equals(row.before(),before.physical.inline())||row.codec()!=before.physical.codec.id()
                    ||!Arrays.equals(row.after(),packed)))throw new IOException("coupled held FULL differs from exact planned image");
            boolean publishing=false;
            try(var file=AnvilRegionFile.openExistingDurable(region,wanted.regionX(),wanted.regionZ())){
                var now=read(file,wanted,true);
                if(!samePhysical(now,before.physical))throw new IOException("declared physical before-image changed");
                file.checkEncodedReplacePreflight(wanted,packed.length,now.codec);
                checkOwner();if(!permit.get())throw new IOException("declared ticket publication withdrawn");
                publishing=true;file.writePreflightCompressed(wanted,packed,now.codec,row==null?(int)Instant.now().getEpochSecond():row.afterTimestamp());file.force();
                var written=read(file,wanted);
                if(!Arrays.equals(bytes,written.nbt)||row!=null&&(written.timestamp()!=row.afterTimestamp()
                        ||!Arrays.equals(written.inline(),row.afterInline())))throw new IOException("declared ticket write readback differs");
                bodies.put(wanted,new Body(written,updated));
                if(ordinary)edit.committed=true;
                if(row!=null)edit.coupledSaved.add(wanted);
            }catch(IOException|RuntimeException failure){
                if(publishing)throw world.declaredTerrainUncertain(DeclaredBlockStorage.this,failure);
                if(failure instanceof IOException io)throw io;
                throw new IOException("declared ticket save refused",failure);
            }
        }
        public IOException failedLiveEdit(Throwable failure){
            if(Thread.currentThread()!=owner||edit==null||ticketed!=this)throw new IllegalStateException("foreign declared failed edit");
            return failure instanceof SavedWorldStart.SaveWriteUncertain prior?prior:
                    world.declaredTerrainUncertain(DeclaredBlockStorage.this,failure);
        }
        @Override public synchronized void close(){
            if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign declared ticket owner thread");
            if(retired)return;
            if(ticketed!=this||edit!=null)throw new IllegalStateException("foreign declared ticketed owner or active edit");
            retired=true;bodies.clear();ticketed=null;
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
        public ChunkPos chunk(){return new ChunkPos(x>>4,z>>4);}
        public String physicalSha256(){return source;}
    }
    private record Read(ChunkNbtDocument document,byte[] inline,byte[] nbt,AnvilCompression codec,int timestamp){}
    private ChunkPos position(int x,int y,int z)throws IOException{
        if(x< -29_999_984||x>=29_999_984||z< -29_999_984||z>=29_999_984||y<bounds.minY()||y>=bounds.maxY())throw new IOException("cell outside owned stock dimension");
        return new ChunkPos(x>>4,z>>4);
    }
    private static boolean lit(ChunkNbtDocument doc){return new ByteTag((byte)1).equals(doc.tag().children().get("isLightOn"));}
    private Read read(AnvilRegionFile file,ChunkPos at)throws IOException{return read(file,at,false);}
    private Read read(AnvilRegionFile file,ChunkPos at,boolean allowUnlit)throws IOException{
        byte[] inline=file.readInlineRecord(at).orElseThrow(()->new IOException("declared storage requires an existing inline FULL chunk"));
        var codec=AnvilCompression.fromId(Byte.toUnsignedInt(inline[4]));
        var nbt=codec.decompress(Arrays.copyOfRange(inline,5,inline.length));
        var document=ChunkNbtDocument.read(nbt);
        var fields=document.tag().children();
        if(!document.position().equals(at)||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(fields.get("DataVersion"))
                ||document.status().filter(s->s.equals("full")||s.equals("minecraft:full")).isEmpty()
                ||!lit(document)&&!(allowUnlit&&(fields.get("isLightOn")==null||new ByteTag((byte)0).equals(fields.get("isLightOn"))))
                ||!new IntTag(bounds.minSection()).equals(fields.get("yPos")))
            throw new IOException("declared storage requires supported current FULL chunk with exact dimension bounds");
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
