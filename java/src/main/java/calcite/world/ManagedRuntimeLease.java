package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Bounded private managed Anvil owners: stock End resident/PREGEN and
 * actual paused stock noise Overworld with a proven initial farm result.
 * No foreign stores, live generated residents/POI sidecars, guest/player capability
 * or unrestricted mutable terrain gameplay. The named rescue journal is bound to the
 * exact descriptor and owned centers before recovery. */
public final class ManagedRuntimeLease implements TicketedStockChunks.Storage,AutoCloseable {
    private final Path root,folder,region,journal,receipt;
    private final FileLock lock;
    private final String name;
    private final CompoundTag descriptor;
    private final StockWorldGeneration generator;
    private final calcite.runtime.StockSpawnSettings emptyFarm;
    private final boolean farm;
    private final ManagedTimedTerrain timedTerrain;
    private final Path environmentBundle;
    private EnvironmentOracle stockEnvironment;
    private calcite.runtime.StockStationRecipes stockStations;
    private final ChunkPos center;
    private final Set<ChunkPos> allowed,centers;
    private final ManagedOrdinaryLedger ordinaryLedger;
    private final boolean resident,hostileMode,slimeMode;
    private final String residentIdentity;
    private final ItemEntityAnvil entityStore;
    private WorldTimeFiles.Image clockImage;
    private ManagedResidentBank.LocalClock persistedLocal;
    private SavedWorldClocks localClocks;
    private boolean explicitLocalTime;
    private final Map<String,Tag> localSettingsEdits=new LinkedHashMap<>();
    private final boolean borderMode;
    private boolean borderStateOwner;
    private final PreparedWorldBorder liveBorder;
    private int residentSteps;
    private long residentTick;
    private final SavedChunkTicks ticks;
    private final StockWorldRescue rescue;
    private byte[] identity;
    private final SavedChunkFeed.Dimension bounds;
    private boolean closed,failed,appended;
    private final Runnable release;
    @FunctionalInterface interface Cut {void appended()throws IOException;}
    private Cut witness,residentWitness;

    static Path receiptPath(Path root,String name){return root.resolve(".calcite-java-managed-live").resolve(ManagedRealmRollback.key(name)+".txt");}
    static void requireAbsent(Path root,String name)throws IOException{
        var file=receiptPath(root,name);var dir=file.getParent();
        if(Files.exists(dir,NOFOLLOW_LINKS)&&!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("invalid managed runtime receipt directory");
        if(Files.exists(file,NOFOLLOW_LINKS))throw new IOException("managed world has a dedicated runtime journal owner");
    }
    private static void empty(Path path)throws IOException{
        try(var files=Files.list(path)){if(files.findAny().isPresent())throw new IOException("managed runtime supports no sidecars");}
    }
    private static String hash(byte[] b){return SavedWorldWritePlan.digest(b);}
    private static void exactShape(Path root,Path folder,CompoundTag descriptor,boolean resident,boolean farm)throws IOException{
        ManagedRealmSnapshot.preflight(root,folder,descriptor);
        Path data=folder.resolve("data");
        if(!resident)ManagedRealmSnapshot.absent(data);
        else if(Files.exists(data,NOFOLLOW_LINKS)){
            Path minecraft=data.resolve("minecraft");
            try(var paths=Files.list(data)){if(!paths.toList().equals(List.of(minecraft)))throw new IOException("foreign managed runtime data");}
            try(var paths=Files.list(minecraft)){if(!paths.toList().equals(List.of(minecraft.resolve("world_border.dat"))))
                throw new IOException("private runtime admits only explicit native local border/clocks");}
        }
        if(!resident&&!farm)empty(folder.resolve("entities"));
        empty(folder.resolve("poi"));
    }
    private static Set<ChunkPos> allowed(ChunkPos center,boolean resident)throws IOException{
        var positions=new LinkedHashSet<ChunkPos>();int range=resident?2:0;
        for(int z=-range;z<=range;z++)for(int x=-range;x<=range;x++){
            var at=new ChunkPos(center.x()+x,center.z()+z);
            if(at.regionX()!=center.regionX()||at.regionZ()!=center.regionZ())
                throw new IOException("private runtime entity halo must fit one physical Anvil region");
            positions.add(at);
        }
        return Collections.unmodifiableSet(positions);
    }
    static Map<ChunkPos,byte[]> physicalRows(Path folder,ChunkPos center,Set<ChunkPos> allowed)throws IOException{
        Path target=folder.resolve("r."+center.regionX()+"."+center.regionZ()+".mca");
        try(var names=Files.list(folder)){
            var all=names.toList();
            if(all.isEmpty())return Map.of();
            if(!all.equals(List.of(target)))throw new IOException("foreign managed runtime region files");
        }
        var rows=new LinkedHashMap<ChunkPos,byte[]>();
        try(var file=AnvilRegionFile.openReadOnly(folder,center.regionX(),center.regionZ())){
            if(!file.diagnostics().isEmpty())throw new IOException("unsafe managed runtime physical region");
            for(int z=0;z<32;z++)for(int x=0;x<32;x++){
                var at=new ChunkPos(center.regionX()*32+x,center.regionZ()*32+z);
                if(!file.hasChunk(at))continue;
                if(!allowed.contains(at))throw new IOException("foreign managed runtime physical slot");
                rows.put(at,file.read(at).orElseThrow());
            }
        }
        return rows;
    }
    private static byte[] physical(Path region,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){
            if(!file.diagnostics().isEmpty())throw new IOException("unsafe managed runtime region");
            return file.read(at).orElse(null);
        }catch(NoSuchFileException missing){
            if(!Files.notExists(region.resolve("r."+at.regionX()+"."+at.regionZ()+".mca"),NOFOLLOW_LINKS))throw missing;
            return null;
        }
    }
    private static boolean matchingBlockEntity(VanillaWorldRegistries registry,int state,String id){
        String name=registry.blockName(registry.blockType(state));return name.equals(id)||id.equals("minecraft:campfire")&&name.equals("minecraft:soul_campfire");
    }
    private static ChunkNbtDocument full(byte[] bytes,ChunkPos center,SavedChunkFeed.Dimension bounds,SavedChunkTicks ticks,calcite.runtime.StockSpawnSettings emptyFarm,long seed,boolean adopted)throws IOException{
        return full(bytes,center,bounds,ticks,emptyFarm,seed,adopted,false);
    }
    private static ChunkNbtDocument full(byte[] bytes,ChunkPos center,SavedChunkFeed.Dimension bounds,SavedChunkTicks ticks,calcite.runtime.StockSpawnSettings emptyFarm,long seed,boolean adopted,boolean farm)throws IOException{
        var doc=ChunkNbtDocument.read(bytes);
        var fields=doc.tag().children();
        if(!doc.position().equals(center)||!new StringTag("minecraft:full").equals(fields.get("status"))||
                !new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION).equals(fields.get("DataVersion"))||
                !new ByteTag((byte)1).equals(fields.get("isLightOn"))||
                emptyFarm==null&&!adopted&&fields.get("block_entities")!=null&&!(fields.get("block_entities") instanceof ListTag list&&list.elements().isEmpty()))
            throw new IOException("managed runtime requires plain current FULL");
        if(emptyFarm!=null&&fields.get("block_entities")!=null){
            if(!(fields.get("block_entities") instanceof ListTag rows)||!rows.elements().isEmpty()&&rows.elementType()!=10)
                throw new IOException("invalid private Overworld saved block entities");
            var seen=new HashSet<calcite.game.BlockPos>();
            for(var raw:rows.elements()){
                if(!(raw instanceof CompoundTag row)||!(row.children().get("id") instanceof StringTag)||
                        !(row.children().get("x") instanceof IntTag x)||!(row.children().get("y") instanceof IntTag y)||!(row.children().get("z") instanceof IntTag z)||
                        x.value()>>4!=center.x()||z.value()>>4!=center.z()||y.value()<bounds.minY()||y.value()>=bounds.maxY()||
                        !seen.add(new calcite.game.BlockPos(x.value(),y.value(),z.value())))
                    throw new IOException("invalid private Overworld block entity position");
            }
        }
        var queues=ticks.read(center,doc.tag());
        if(emptyFarm==null&&!adopted&&(!queues.blocks().isEmpty()||!queues.fluids().isEmpty()))throw new IOException("managed runtime refuses nonempty gameplay queues");
        if(adopted&&(SavedPostProcessing.hasMarks(doc)||SavedPendingBlockEntity.waiting(doc)))throw new IOException("adopted terrain has unresolved block work");
        var terrain=SavedChunkFeed.decodeStock(doc,bounds);
        if(adopted&&fields.get("block_entities")!=null){
            if(!(fields.get("block_entities") instanceof ListTag rows)||!rows.elements().isEmpty()&&rows.elementType()!=10)
                throw new IOException("invalid adopted comparator sidecars");
            var seen=new HashSet<calcite.game.BlockPos>();var registry=VanillaWorldRegistries.v26_4_1();
            for(var raw:rows.elements()){
                if(!(raw instanceof CompoundTag row)||!(row.children().get("id") instanceof StringTag kind)||
                        !(row.children().get("x") instanceof IntTag x)||!(row.children().get("y") instanceof IntTag y)||!(row.children().get("z") instanceof IntTag z)||
                        x.value()>>4!=center.x()||z.value()>>4!=center.z()||y.value()<bounds.minY()||y.value()>=bounds.maxY()||
                        !seen.add(new calcite.game.BlockPos(x.value(),y.value(),z.value()))||
                        !matchingBlockEntity(registry,terrain.world().block(x.value()&15,y.value(),z.value()&15),kind.value()))
                    throw new IOException("adopted managed terrain requires canonical supported block entities");
                boolean comparator=kind.value().equals("minecraft:comparator")&&row.children().keySet().equals(Set.of("id","x","y","z","OutputSignal"))&&
                        row.children().get("OutputSignal") instanceof IntTag signal&&signal.value()>=0&&signal.value()<=15;
                boolean detector=kind.value().equals("minecraft:daylight_detector")&&row.children().keySet().equals(Set.of("id","x","y","z"));
                if(!comparator&&!detector&&!ManagedHeatStation.canonicalStation(row)&&!ManagedHopperContainer.canonical(row)&&!ManagedJukeboxRow.canonical(row)&&!ManagedCampfireRow.canonical(row))throw new IOException("adopted managed terrain requires canonical supported stock sidecars only");
            }
        }
        if(emptyFarm!=null&&!farm&&!emptyFarm.provesNoInitialFarm(seed,center,terrain.world()))
            throw new IOException("private Overworld FULL lacks exact native zero-initial-farm proof");
        return doc;
    }
    private static Map<String,byte[]> logs(Path journal,boolean known)throws IOException{
        if(!Files.exists(journal,NOFOLLOW_LINKS))return Map.of();
        var rows=OfflineWorldRecovery.journals(journal,16<<20);
        try(var files=Files.list(journal)){
            for(var file:files.toList()){
                String leaf=file.getFileName().toString();
                // Exact inert native recovery archives are kept by the
                // existing saver, never reopened or moved by this owner.
                if(!rows.containsKey(leaf)&&!(known&&leaf.matches("applied-[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}-[0-9a-f]{32}")
                        &&Files.isDirectory(file,NOFOLLOW_LINKS)))
                    throw new IOException("foreign managed runtime journal contents");
            }
        }
        for(var name:rows.keySet())if(!name.matches("journal-[0-9]+\\.bin"))throw new IOException("foreign runtime journal writer");
        return rows;
    }
    // The initial descriptor receipt holds no physical authority until the actual
    // ticket's terrain/entity pair is journaled and force-published. A completed
    // receipt binds both entire byte images; even a missing entity row is exact.
    private static byte[] farmIdentity(byte[] base,byte[] terrain,byte[] entity)throws IOException{
        if(terrain==null)throw new IOException("private farm terrain receipt absent");
        return (new String(base,StandardCharsets.US_ASCII)+"farm-full "+hash(terrain)+" "+(entity==null?"none":hash(entity))+"\n").getBytes(StandardCharsets.US_ASCII);
    }
    private static byte[] farmBase(byte[] receipt){
        var text=new String(receipt,StandardCharsets.US_ASCII);int at=text.indexOf("farm-full ");
        return at<0?receipt:text.substring(0,at).getBytes(StandardCharsets.US_ASCII);
    }
    private static void replaceFarmIdentity(Path receipt,byte[] expected,byte[] next)throws IOException{
        if(!Arrays.equals(expected,ManagedRealmRollback.read(receipt)))throw new IOException("private farm receipt changed");
        var stage=receipt.resolveSibling(receipt.getFileName()+".prepare-"+UUID.randomUUID());
        try{
            ManagedRealmRollback.durable(stage,next);
            if(!Arrays.equals(expected,ManagedRealmRollback.read(receipt)))throw new IOException("private farm receipt changed before seal");
            Files.move(stage,receipt,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            RescueFilesystem.syncDirectory(receipt.getParent());
        }finally{Files.deleteIfExists(stage);}
    }
    private static void farmEntities(byte[] raw,ChunkPos center,SavedChunkFeed.Dimension bounds)throws IOException{
        if(raw==null)return;
        try{
            if(!(calcite.wire.NbtCodec.readNamed(raw,calcite.wire.NbtCodec.DEFAULT_LIMITS).tag() instanceof CompoundTag tag))throw new IOException("private farm entity record is not compound");
            var decoded=EntityChunkData.readCurrent(center,tag);var rows=decoded.entities();
            if(decoded.placement()!=EntityChunkData.Placement.RIGHT||!decoded.diagnostics().isEmpty()||rows.isEmpty()||rows.size()>128||
                    !Arrays.equals(raw,calcite.wire.NbtCodec.writeNamed(new calcite.wire.NbtCodec.Named("",EntityChunkData.writeCurrent(center,rows)))))
                throw new IOException("private farm entity record not canonical");
            var ids=new HashSet<UUID>();
            for(var row:rows){
                var f=row.children();var type=f.get("id");var id=calcite.game.EntityUuids.read(f.get("UUID"));
                if(!(type instanceof StringTag kind)||!Set.of("minecraft:cow","minecraft:mooshroom","minecraft:pig","minecraft:sheep","minecraft:chicken").contains(kind.value())||
                        id==null||!ids.add(id)||f.containsKey("Passengers")||!(f.get("Pos") instanceof ListTag pos)||pos.elements().size()!=3||
                        !(pos.elements().get(0) instanceof DoubleTag x)||!(pos.elements().get(1) instanceof DoubleTag y)||!(pos.elements().get(2) instanceof DoubleTag z)||
                        !Double.isFinite(x.value())||!Double.isFinite(y.value())||!Double.isFinite(z.value())||
                        (int)Math.floor(x.value())>>4!=center.x()||(int)Math.floor(z.value())>>4!=center.z()||y.value()<bounds.minY()||y.value()>=bounds.maxY())
                    throw new IOException("private farm entity identity or position unsupported");
            }
        }catch(IllegalArgumentException invalid){throw new IOException("invalid private farm entity image",invalid);}
    }
    private static byte[] farmJournalRow(RescueJournalFrames.Record row)throws IOException{
        byte[] p=row.payload();
        if(row.kind()!=1||p.length<5||ByteBuffer.wrap(p).getInt()!=p.length-4||p[4]!=AnvilCompression.DEFLATE.id())
            throw new IOException("wrong private farm journal encoding");
        return AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(p,5,p.length));
    }
    /** Dedicated local paused PREGEN, with one source-proved terrain and optional
     * generated farm sidecar. Never adopts physical rows or admits resident ticks. */
    private static ManagedRuntimeLease openFarm(Path root,Path folder,String name,CompoundTag descriptor,StockWorldGeneration generator,
            ChunkPos center,Path journal,FileLock lock,SavedChunkTicks ticks,calcite.runtime.StockSpawnSettings settings,Runnable release)throws IOException{
        var allowed=Set.of(center);Path region=folder.resolve("region"),entities=folder.resolve("entities"),receipt=receiptPath(root,name);
        var bounds=new SavedChunkFeed.Dimension(generator.level().minY(),generator.level().height()/16,generator.sky());
        byte[] base=("managed runtime v1\n"+name+"\n"+hash(Files.readAllBytes(folder.resolve("calcite-world.dat")))+"\n"+
                hash(journal.toString().getBytes(StandardCharsets.UTF_8))+"\n"+center.x()+" "+center.z()+"\noverworld initial farm v1\n").getBytes(StandardCharsets.US_ASCII);
        byte[] terrain=physicalRows(region,center,allowed).get(center),entity=physicalRows(entities,center,allowed).get(center);
        boolean known=Files.exists(receipt,NOFOLLOW_LINKS);
        if(known&&!Files.isDirectory(receipt.getParent(),NOFOLLOW_LINKS))throw new IOException("invalid private farm receipt directory");
        byte[] identity=known?ManagedRealmRollback.read(receipt):base;
        boolean sealed=!Arrays.equals(identity,base);
        if(sealed&&!Arrays.equals(identity,farmIdentity(base,terrain,entity)))throw new IOException("private farm physical receipt differs");
        var pending=logs(journal,known);
        if(!known&&(terrain!=null||entity!=null||!pending.isEmpty()))throw new IOException("unowned private farm terrain, entity or journal");
        byte[] journalTerrain=null,journalEntity=null;
        String key="dimensions/"+name.replace(':','/'),slot="/c."+center.x()+"."+center.z()+".chunk";
        for(var image:pending.values()){
            var read=RescueJournalFrames.read(image);
            if(read.problem()!=null||read.torn()!=0)throw new IOException("invalid private farm journal frame");
            for(var batch:read.batches()){
                if(journalTerrain!=null||batch.records().isEmpty()||batch.records().size()>2)throw new IOException("multiple or invalid private farm publications");
                var terrainRow=batch.records().getFirst();
                if(!terrainRow.key().equals(key+"/region"+slot))throw new IOException("private farm journal lacks leading terrain record");
                journalTerrain=farmJournalRow(terrainRow);
                if(batch.records().size()==2){
                    var entityRow=batch.records().getLast();
                    if(!entityRow.key().equals(key+"/entities"+slot))throw new IOException("foreign private farm journal sidecar");
                    journalEntity=farmJournalRow(entityRow);
                }
            }
        }
        if(journalTerrain!=null){
            if(terrain!=null&&!Arrays.equals(terrain,journalTerrain)||entity!=null&&!Arrays.equals(entity,journalEntity)||
                    sealed&&!Arrays.equals(identity,farmIdentity(base,journalTerrain,journalEntity)))throw new IOException("private farm physical/journal cut differs");
            terrain=journalTerrain;entity=journalEntity;
        }else if(!sealed&&(terrain!=null||entity!=null))throw new IOException("unsealed physical private farm without paired journal");
        if(terrain!=null)full(terrain,center,bounds,ticks,settings,generator.seed(),false,true);
        farmEntities(entity,center,bounds);
        if(!known){requireAbsent(root,name);RescueFilesystem.createDirectories(receipt.getParent());
            ManagedRealmRollback.durable(receipt,identity);RescueFilesystem.syncDirectory(receipt.getParent());}
        var rescue=StockWorldRescue.open(root,journal,root.getFileName().toString(),16L<<20,lock);
        try{
            if(!Arrays.equals(terrain,physicalRows(region,center,allowed).get(center))||
                    !Arrays.equals(entity,physicalRows(entities,center,allowed).get(center)))throw new IOException("cold private farm paired recovery differs");
            if(terrain!=null&&!sealed){var next=farmIdentity(base,terrain,entity);replaceFarmIdentity(receipt,identity,next);identity=next;}
            var clock=WorldTimeFiles.Image.capture(folder.resolve("data/minecraft/world_border.dat"));
            return new ManagedRuntimeLease(root,folder,name,descriptor,generator,center,journal,receipt,identity,lock,ticks,rescue,bounds,allowed,allowed,
                    null,false,"none",clock,false,false,settings,false,null,true,release);
        }catch(IOException|RuntimeException failed){try{rescue.close();}catch(IOException close){failed.addSuppressed(close);}throw failed;}
    }
    // Wet ordinary bodies, campfire-produced items and thunder/lightning
    // require different actual owners. Rain's existing frozen sky and native
    // daylight paths can execute with this exact inert resident cut only.
    private static void requireRainScope(Path region,Path entities,ChunkPos center,Set<ChunkPos> allowed)throws IOException{
        ManagedOrdinaryLedger.requireRainEmptyRoster(entities,center,allowed);
        for(byte[] raw:physicalRows(region,center,allowed).values()){
            var doc=ChunkNbtDocument.read(raw);
            if(doc.tag().children().get("block_entities") instanceof ListTag rows)
                for(var body:rows.elements())if(!(body instanceof CompoundTag row&&new StringTag("minecraft:daylight_detector").equals(row.children().get("id"))))
                    throw new IOException("frozen managed rain requires daylight-only block entity terrain");
        }
    }
    static ManagedRuntimeLease open(Path root,Path folder,String name,CompoundTag descriptor,StockWorldGeneration generator,
            ChunkPos center,Path requested,FileLock lock,SavedChunkTicks ticks,boolean resident,Set<ChunkPos> ordinaryCenters,calcite.runtime.StockSpawnSettings emptyFarm,boolean adopted,boolean wet,Path environmentBundle,boolean farm,Runnable release)throws IOException{
        if(!lock.isValid()||lock.isShared())throw new IOException("managed runtime requires exact exclusive lease");
        if(!name.equals(generator.dimension())||generator.seed()!=((LongTag)descriptor.children().get("seed")).value())
            throw new IOException("managed runtime generator differs");
        if(Math.abs((long)center.x())>1_800_000||Math.abs((long)center.z())>1_800_000)
            throw new IOException("managed runtime center outside bounds");
        exactShape(root,folder,descriptor,resident,farm);
        boolean ordinary=ordinaryCenters!=null;
        if(adopted&&(!ordinary||!resident||emptyFarm!=null||!generator.stockInitialFarmGeneration()))throw new IOException("invalid adopted resident Overworld owner");
        if(farm&&(resident||ordinary||adopted||emptyFarm==null||!generator.stockInitialFarmGeneration()))
            throw new IOException("private generated farm requires exact paused stock noise Overworld");
        if(emptyFarm!=null&&!farm&&(resident||ordinary||!generator.stockInitialFarmGeneration()||
                !calcite.runtime.StockSpawnSettings.zeroInitialFarmRoll(generator.seed(),center)))
            throw new IOException("private negative-farm owner requires exact paused stock noise Overworld and native zero first roll");
        Set<ChunkPos> centers;
        if(ordinary){
            if(!resident||ordinaryCenters.isEmpty()||ordinaryCenters.size()>4||!ordinaryCenters.contains(center))
                throw new IOException("ordinary managed runtime expects up to four explicit nearby centers");
            var ordered=ordinaryCenters.stream().sorted(Comparator.comparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x)).toList();
            var checked=new LinkedHashSet<ChunkPos>();
            for(var at:ordered){
                if(Math.abs((long)at.x()-center.x())>1||Math.abs((long)at.z()-center.z())>1||
                        at.regionX()!=center.regionX()||at.regionZ()!=center.regionZ())throw new IOException("ordinary managed center outside bounded region");
                checked.add(at);
            }
            centers=Collections.unmodifiableSet(checked);
        }else centers=Set.of(center);
        var halo=new LinkedHashSet<ChunkPos>();for(var at:centers)halo.addAll(allowed(at,resident));
        Set<ChunkPos> allowed=Collections.unmodifiableSet(halo);
        var stage=root.resolve(".calcite-java-managed-stages").resolve(ManagedRealmRollback.key(name)+".txt");
        ManagedRealmSnapshot.absent(stage);ManagedRealmSnapshot.absent(stage.resolveSibling(stage.getFileName()+".full"));
        var journal=requested.toAbsolutePath().normalize();
        if(journal.startsWith(root)||root.startsWith(journal))throw new IOException("managed runtime journal must be separate");
        for(var parent=journal;parent!=null;parent=parent.getParent())if(Files.exists(parent,NOFOLLOW_LINKS)&&!Files.isDirectory(parent,NOFOLLOW_LINKS))
            throw new IOException("managed runtime journal path not real");
        if(farm)return openFarm(root,folder,name,descriptor,generator,center,journal,lock,ticks,emptyFarm,release);
        var region=folder.resolve("region");var receipt=receiptPath(root,name);
        var entities=folder.resolve("entities");
        byte[] oldEntity=resident&&!ordinary?physicalRows(entities,center,Set.of(center)).get(center):null;
        ManagedResidentBank.Roster oldResident=resident&&!ordinary?ManagedResidentBank.roster(oldEntity,center):null;
        if(oldResident!=null)oldResident.checkBudget();
        String residentIdentity=oldResident==null?"none":oldResident.identity();
        Path clockPath=folder.resolve("data/minecraft/world_border.dat");
        var oldClockImage=WorldTimeFiles.Image.capture(clockPath);
        var oldClock=ManagedResidentBank.local(oldClockImage.bytes());
        if(ordinary&&oldClock==null)throw new IOException("ordinary private resident requires explicit local clock");
        if(wet){
            var weather=oldClock==null?Optional.<PreparedOverworldEnvironment.Weather>empty():oldClock.weather();
            if(!adopted||weather.isEmpty()||!weather.get().raining()||weather.get().thundering())
                throw new IOException("frozen rain requires explicit local rain-only bank");
            requireRainScope(region,entities,center,allowed);
        }
        boolean known=Files.exists(receipt,NOFOLLOW_LINKS);
        if(known&&!Files.isDirectory(receipt.getParent(),NOFOLLOW_LINKS))throw new IOException("invalid managed runtime receipt");
        byte[] knownIdentity=known?ManagedRealmRollback.read(receipt):null;
        boolean moving=oldClock!=null&&!new LongTag(0).equals(oldClock.data().children().getOrDefault("lerp_time",new LongTag(0)));
        boolean borderStateOwner=adopted&&known&&new String(knownIdentity,StandardCharsets.US_ASCII).contains("\nsaved overworld v3\nlocal-border-v3 ");
        boolean borderMode=ordinary&&(borderStateOwner||moving||known&&new String(knownIdentity,StandardCharsets.US_ASCII).matches("(?s).*\\nlocal-moving-border [0-9a-f]{64}\\n"));
        if(oldClock!=null&&(!resident||moving&&!borderMode))throw new IOException("private moving border requires ordinary resident owner");
        if(borderMode)oldClock.canonicalBorder();
        var binding="managed runtime v1\n"+name+"\n"+hash(Files.readAllBytes(folder.resolve("calcite-world.dat")))+"\n"+
            hash(journal.toString().getBytes(StandardCharsets.UTF_8))+"\n"+center.x()+" "+center.z()+"\n";
        byte[] legacyIdentity=(ordinary?binding+"ordinary "+String.join(";",centers.stream().map(ManagedOrdinaryLedger::label).toList())+"\n"+(adopted?"saved overworld v1\n":"")+
                (borderMode?"local-moving-border "+ManagedResidentBank.digest(oldClock.stableBorder()):"local-clock "+ManagedResidentBank.digest(oldClock.stable()))+"\n":
                resident?binding+"resident "+residentIdentity+"\n"+
                (oldClock==null?"":"local-clock "+ManagedResidentBank.digest(oldClock.stable())+"\n"):emptyFarm==null?binding:binding+"overworld no initial farm v1\n").getBytes(StandardCharsets.US_ASCII);
        byte[] identity=legacyIdentity;
        if(adopted){
            identity=(binding+"ordinary "+String.join(";",centers.stream().map(ManagedOrdinaryLedger::label).toList())+"\n"+
                    (borderStateOwner?"saved overworld v3\nlocal-border-v3 "+ManagedResidentBank.digest(oldClock.adoptionBorderBasis()):
                            "saved overworld v2\n"+(borderMode?"local-moving-border ":"local-clock ")+ManagedResidentBank.digest(oldClock.adoptionBasis(borderMode)))+"\n").getBytes(StandardCharsets.US_ASCII);
        }
        // A v1 receipt can migrate only after it still exactly matches the
        // physical source and the ordinary ledger completes its usual exact
        // before/after recovery. No repair/admission by hash alone.
        boolean migrate=adopted&&known&&Arrays.equals(knownIdentity,legacyIdentity);
        var before=physicalRows(region,center,allowed);var pending=logs(journal,known);
        if(known){
            var actual=knownIdentity;
            if(!Arrays.equals(identity,actual)&&resident&&!ordinary&&oldClock==null){
                for(String previous:oldResident.legacyItemIdentities()){
                    var legacy=(binding+"resident "+previous+"\n").getBytes(StandardCharsets.US_ASCII);
                    if(Arrays.equals(actual,legacy)){identity=actual;break;}
                }
            }
            if(!migrate&&!Arrays.equals(identity,actual))throw new IOException("managed runtime descriptor, center or journal differs");
        }else{
            if((adopted?!before.keySet().equals(allowed):!before.isEmpty())||!pending.isEmpty())throw new IOException("unowned runtime terrain or journal");
            requireAbsent(root,name);
            RescueFilesystem.createDirectories(receipt.getParent());
        }
        var bounds=new SavedChunkFeed.Dimension(generator.level().minY(),generator.level().height()/16,generator.sky());
        if(adopted&&!before.keySet().equals(allowed))throw new IOException("adopted existing terrain halo incomplete");
        for(var row:before.entrySet())full(row.getValue(),row.getKey(),bounds,ticks,emptyFarm,generator.seed(),adopted);
        if(adopted&&!known)new ManagedTimedTerrain(region,center,allowed,ticks); // validate before creating owner receipts
        var ledger=ordinary?ManagedOrdinaryLedger.open(receipt,entities,clockPath,center,allowed,known,borderMode,adopted?region:null):null;
        if(!known){ManagedRealmRollback.durable(receipt,identity);RescueFilesystem.syncDirectory(receipt.getParent());}
        var latest=new LinkedHashMap<>(before);byte[] nextEntity=null,nextClock=null;
        var keys=new HashMap<String,ChunkPos>();
        for(var at:allowed)keys.put("dimensions/"+name.replace(':','/')+"/region/c."+at.x()+"."+at.z()+".chunk",at);
        String entityKey="dimensions/"+name.replace(':','/')+"/entities/c."+center.x()+"."+center.z()+".chunk";
        String clockKey="dimensions/"+name.replace(':','/')+"/data/minecraft/world_border.dat";
        var ordinaryKeys=new HashMap<String,String>();
        for(var at:allowed)ordinaryKeys.put("dimensions/"+name.replace(':','/')+"/entities/c."+at.x()+"."+at.z()+".chunk",ManagedOrdinaryLedger.label(at));
        ordinaryKeys.put(clockKey,"clock");
        if(adopted)keys.forEach((key,at)->ordinaryKeys.put(key,ManagedOrdinaryLedger.terrainLabel(at)));
        var ordinaryRecords=new TreeMap<String,String>();boolean ordinaryBatch=false;
        for(var image:pending.values()){
            var read=RescueJournalFrames.read(image);
            if(read.problem()!=null||read.torn()!=0)throw new IOException("invalid managed runtime journal frame");
            for(var batch:read.batches()){
                if(ordinary&&batch.records().stream().anyMatch(r->ordinaryKeys.containsKey(r.key()))){
                    if(ordinaryBatch)throw new IOException("multiple ordinary managed checkpoints");ordinaryBatch=true;
                    for(var record:batch.records()){
                        String label=ordinaryKeys.get(record.key());byte[] payload=record.payload(),raw;
                        if(record.kind()!=1||label==null)throw new IOException("foreign ordinary managed checkpoint record");
                        if(label.equals("clock"))raw=payload;
                        else if(payload.length==0)raw=null;
                        else{
                            if(payload.length<5||ByteBuffer.wrap(payload).getInt()!=payload.length-4||payload[4]!=AnvilCompression.DEFLATE.id())
                                throw new IOException("wrong ordinary resident encoding");
                            raw=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(payload,5,payload.length));
                        }
                        RescueJournalPlan.validateCheckpointRecord(1,record.key(),payload);
                        var terrainAt=keys.get(record.key());
                        if(adopted&&terrainAt!=null){
                            if(raw==null)throw new IOException("adopted terrain cannot clear a physical column");
                            full(raw,terrainAt,bounds,ticks,null,generator.seed(),true);latest.put(terrainAt,raw);
                        }
                        if(ordinaryRecords.putIfAbsent(label,ManagedOrdinaryLedger.digest(raw))!=null)
                            throw new IOException("duplicate ordinary managed checkpoint record");
                    }
                    continue;
                }
                boolean clockRecord=batch.records().stream().anyMatch(r->r.key().equals(clockKey));
                if(clockRecord&&(oldClock==null||batch.records().size()!=2||
                        batch.records().stream().noneMatch(r->r.key().equals(entityKey))))
                    throw new IOException("orphan private resident clock record");
                for(var record:batch.records()){
                var at=keys.get(record.key());boolean entity=resident&&record.key().equals(entityKey),clock=clockRecord&&record.key().equals(clockKey);
                if(record.kind()!=1||at==null&&!entity&&!clock)throw new IOException("foreign managed runtime journal row");
                var payload=record.payload();
                if(clock){
                    if(nextClock!=null)throw new IOException("multiple private local clock checkpoints");
                    ManagedResidentBank.forward(oldClock,ManagedResidentBank.local(payload));nextClock=payload;continue;
                }
                if(payload.length<5||ByteBuffer.wrap(payload).getInt()!=payload.length-4||payload[4]!=AnvilCompression.DEFLATE.id())
                    throw new IOException("wrong managed runtime encoding");
                var raw=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(payload,5,payload.length));
                if(entity){
                    if(nextEntity!=null)throw new IOException("unsupported multiple private resident checkpoints");
                    ManagedResidentBank.forward(oldResident,ManagedResidentBank.roster(raw,center));nextEntity=raw;
                }else{
                    full(raw,at,bounds,ticks,emptyFarm,generator.seed(),adopted);
                    var existing=latest.putIfAbsent(at,raw);
                    if(existing!=null&&!Arrays.equals(existing,raw))throw new IOException("stale or conflicting managed runtime journal row");
                }
                }
            }
        }
        var ordinaryExpected=ordinary?ledger.expected(ordinaryRecords):null;
        var rescue=StockWorldRescue.open(root,journal,root.getFileName().toString(),16L<<20,lock);
        try{
            var restored=physicalRows(region,center,allowed);
            if(!latest.keySet().equals(restored.keySet()))throw new IOException("managed runtime cold journal recovery differs");
            for(var row:latest.entrySet())if(!Arrays.equals(row.getValue(),restored.get(row.getKey())))
                throw new IOException("managed runtime cold terrain recovery differs");
            if(resident&&!ordinary&&!Arrays.equals(nextEntity!=null?nextEntity:oldEntity,physical(entities,center)))
                throw new IOException("managed runtime cold entity recovery differs");
            var restoredClock=WorldTimeFiles.Image.capture(clockPath);
            if(ordinary)ledger.recover(ordinaryExpected);
            else if(!Arrays.equals(nextClock!=null?nextClock:oldClockImage.bytes(),restoredClock.bytes()))
                throw new IOException("managed runtime cold local clock recovery differs");
            if(adopted){
                var recoveredWeather=ManagedResidentBank.local(restoredClock.bytes()).weather();
                if(recoveredWeather.isPresent()&&recoveredWeather.get().thundering())throw new IOException("managed thunder owner absent");
                if(recoveredWeather.isPresent()&&recoveredWeather.get().raining())requireRainScope(region,entities,center,allowed);
            }
            if(migrate){
                if(!Arrays.equals(knownIdentity,ManagedRealmRollback.read(receipt)))throw new IOException("adopted receipt changed during recovery");
                var temp=receipt.resolveSibling(receipt.getFileName()+".prepare-"+UUID.randomUUID());
                ManagedRealmRollback.durable(temp,identity);
                Files.move(temp,receipt,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                RescueFilesystem.syncDirectory(receipt.getParent());
            }
            return new ManagedRuntimeLease(root,folder,name,descriptor,generator,center,journal,receipt,identity,lock,ticks,rescue,bounds,allowed,centers,ledger,resident,residentIdentity,restoredClock,borderMode,borderStateOwner,emptyFarm,adopted,environmentBundle,false,release);
        }catch(IOException|RuntimeException failed){try{rescue.close();}catch(IOException close){failed.addSuppressed(close);}throw failed;}
    }
    private ManagedRuntimeLease(Path root,Path folder,String name,CompoundTag descriptor,StockWorldGeneration generator,
            ChunkPos center,Path journal,Path receipt,byte[] identity,FileLock lock,SavedChunkTicks ticks,
            StockWorldRescue rescue,SavedChunkFeed.Dimension bounds,Set<ChunkPos> allowed,Set<ChunkPos> centers,ManagedOrdinaryLedger ledger,boolean resident,String residentIdentity,
            WorldTimeFiles.Image restoredClock,boolean borderMode,boolean borderStateOwner,calcite.runtime.StockSpawnSettings emptyFarm,boolean adopted,Path environmentBundle,boolean farm,Runnable release)throws IOException{
        this.root=root;this.folder=folder;this.region=folder.resolve("region");this.name=name;this.descriptor=descriptor;
        this.generator=generator;this.emptyFarm=emptyFarm;this.farm=farm;this.environmentBundle=environmentBundle;this.center=center;this.timedTerrain=adopted?new ManagedTimedTerrain(region,center,allowed,ticks):null;this.journal=journal;this.receipt=receipt;this.identity=identity;
        this.lock=lock;this.ticks=ticks;this.rescue=rescue;this.bounds=bounds;this.release=release;
        this.allowed=allowed;this.centers=centers;this.ordinaryLedger=ledger;this.resident=resident;
        var families=ledger==null?null:ledger.families();
        this.hostileMode=families!=null&&families.hostiles();this.slimeMode=families!=null&&families.slime();this.residentIdentity=residentIdentity;
        this.clockImage=restoredClock;this.persistedLocal=ManagedResidentBank.local(restoredClock.bytes());
        this.localClocks=persistedLocal==null?null:persistedLocal.clocks();
        this.borderMode=borderMode;this.borderStateOwner=borderStateOwner;this.liveBorder=persistedLocal==null?new PreparedWorldBorder(PreparedWorldBorder.Settings.defaults(),29_999_984):persistedLocal.border();
        this.entityStore=resident?new ItemEntityAnvil(folder.resolve("entities"),images->{
            synchronized(this){
                active();
                if(ordinaryLedger!=null){checkpointOrdinary(images);return;}
                if(images.size()!=1||!images.containsKey(center)||images.get(center)==null)
                    throw new IOException("private resident write outside single existing item");
                var prior=ManagedResidentBank.roster(physical(folder.resolve("entities"),center),center);
                var next=ManagedResidentBank.roster(AnvilCompression.DEFLATE.decompress(images.get(center)),center);
                if(!residentIdentity.equals(next.identity()))throw new IOException("private resident identity changed");
                ManagedResidentBank.forward(prior,next);
                String key="dimensions/"+name.replace(':','/');
                if(localClocks!=null&&!localClocks.clocks().equals(persistedLocal.clocks().clocks())){
                    var payload=persistedLocal.with(localClocks);
                    clockImage=WorldTimeFiles.writeSavedData(clockImage,payload,stages->{
                        if(stages.size()!=1||!stages.getFirst().target().equals(clockImage.path()))
                            throw new IOException("private local clock stage target differs");
                        var clock=Files.readAllBytes(stages.getFirst().temporary());
                        ManagedResidentBank.forward(persistedLocal,ManagedResidentBank.local(clock));
                        rescue.managedResidentCheckpoint(key,center,images.get(center),clock,residentTick);
                        appended=true;
                        if(residentWitness!=null)residentWitness.appended();
                    });
                    persistedLocal=ManagedResidentBank.local(clockImage.bytes());
                }else{
                    rescue.entities(key+"/entities",images);appended=true;
                    if(residentWitness!=null)residentWitness.appended();
                }
            }
        }):farm?ItemEntityAnvil.coupledReader(folder.resolve("entities")):null;
    }
    private void checkpointOrdinary(Map<ChunkPos,byte[]> images)throws IOException{
        validateManagedItemImages(images);
        var terrain=timedTerrain==null?Map.<ChunkPos,StockWorldRescue.TerrainImage>of():timedTerrain.images(residentTick);
        var compressed=new LinkedHashMap<ChunkPos,byte[]>();terrain.forEach((at,image)->compressed.put(at,image.deflate()));
        if(localChanged()){
            var payload=localPayload();
            clockImage=WorldTimeFiles.writeSavedData(clockImage,payload,stages->{
                if(stages.size()!=1||!stages.getFirst().target().equals(clockImage.path()))throw new IOException("ordinary managed clock stage differs");
                appendOrdinary(images,Files.readAllBytes(stages.getFirst().temporary()),terrain,compressed);
            });
            persistedLocal=ManagedResidentBank.local(clockImage.bytes());residentSteps=0;explicitLocalTime=false;localSettingsEdits.clear();
        }else if(!images.isEmpty()||!terrain.isEmpty())appendOrdinary(images,null,terrain,compressed);
    }
    private void appendOrdinary(Map<ChunkPos,byte[]> images,byte[] clock,Map<ChunkPos,StockWorldRescue.TerrainImage> terrain,Map<ChunkPos,byte[]> compressed)throws IOException{
        // Only a time set accepted by this lease permits a non-forward clock.
        // localPayload derives every field from the owned bank, persistent source
        // and (when present) independently stepped native border.
        ordinaryLedger.begin(images,clock,compressed,(explicitLocalTime||!localSettingsEdits.isEmpty()||borderStateOwner)&&clock!=null?localPayload():null,borderStateOwner);
        rescue.managedOrdinaryCheckpoint("dimensions/"+name.replace(':','/'),images,clock,terrain,residentTick);appended=true;
        if(residentWitness!=null)residentWitness.appended();
        if(timedTerrain!=null)timedTerrain.publish(residentTick);
    }
    public boolean adoptedOverworld(){return timedTerrain!=null;}
    public boolean campfireMode(){return timedTerrain!=null&&timedTerrain.hasCampfires();}
    public long residentTerrainAge(){return timedTerrain==null?0:timedTerrain.age();}
    public synchronized void startResidentAge(long time)throws IOException{
        active();if(timedTerrain!=null){if(time<timedTerrain.age())throw new IOException("adopted resident age before physical source");residentTick=time;}
    }
    public record Due(boolean fluid,calcite.game.ScheduledBlockTicks.Saved row){}
    public synchronized List<Due> beforeResidentTurn(long time)throws IOException{
        active();if(timedTerrain==null)return List.of();
        if(time!=residentTick+1||residentSteps>=100)throw new IOException("adopted resident time outside bounded drain");return timedTerrain.beforeTurn(time);
    }
    public synchronized void beginAdoptedPhase(boolean fluid,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed scheduled phase owner absent");timedTerrain.beginPhase(fluid,time);
    }
    public synchronized void verifyAdoptedFootprint(Set<ChunkPos> terrain,Set<ChunkPos> ticking)throws IOException{
        active();if(timedTerrain==null)throw new IOException("managed scheduled terrain owner absent");timedTerrain.verifyFootprint(terrain,ticking);
    }
    public synchronized void beginAdoptedCallback(Due due,Set<ChunkPos> terrain,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed scheduled turn owner absent");timedTerrain.beginCallback(due,terrain);
    }
    public synchronized EnvironmentOracle stockEnvironment()throws IOException{
        active();if(timedTerrain==null||environmentBundle==null)throw new IOException("managed stock environment owner absent");
        if(stockEnvironment==null)stockEnvironment=EnvironmentOracle.open(environmentBundle,false);
        return stockEnvironment;
    }
    public synchronized calcite.runtime.StockStationRecipes stockStations()throws IOException{
        active();if(timedTerrain==null||environmentBundle==null)throw new IOException("managed stock station assets unavailable");
        if(stockStations==null){
            var registry=calcite.wire.PinnedVanillaRegistrySnapshot.load(environmentBundle.resolveSibling("registry-wire-779.bin"));
            if(!registry.pristineVerifiedExport())throw new IOException("managed station requires pristine stock registry");
            stockStations=calcite.runtime.StockStationRecipes.load(environmentBundle,registry);
        }
        return stockStations;
    }
    /** The existing native suction box is admitted for one actual stationary
     * plain item above each selected hopper. No entityInside or inventory
     * entity fallback is impersonated by this block-entity phase. */
    public record HopperItemSource(UUID uuid,calcite.game.BlockPos hopper,calcite.game.Vec3 position,String item,int count){}
    private Map<calcite.game.BlockPos,HopperItemSource> hopperItems;
    private HopperItemSource pendingSuction;
    private int pendingSuctionCount;
    private static calcite.game.Vec3 hopperVector(Tag raw)throws IOException{
        if(!(raw instanceof ListTag list)||list.elementType()!=6||list.elements().size()!=3)throw new IOException("invalid hopper resident vector");
        return new calcite.game.Vec3(((DoubleTag)list.elements().get(0)).value(),((DoubleTag)list.elements().get(1)).value(),((DoubleTag)list.elements().get(2)).value());
    }
    private static HopperItemSource hopperItem(CompoundTag row,calcite.game.BlockPos pos)throws IOException{
        var fields=row.children();var uuid=calcite.game.EntityUuids.read(fields.get("UUID"));
        if(uuid==null||!new StringTag("minecraft:item").equals(fields.get("id"))||!new ByteTag((byte)1).equals(fields.get("NoGravity"))||
                fields.containsKey("Owner")||fields.containsKey("Thrower")||!(fields.get("Item") instanceof CompoundTag item)||
                !item.children().keySet().equals(Set.of("id","count"))||!(fields.get("Age") instanceof ShortTag age)||age.value()<0||age.value()>=6000)
            throw new IOException("managed hopper requires an exact plain stationary resident item");
        var position=hopperVector(fields.get("Pos"));var velocity=hopperVector(fields.get("Motion"));
        // Complete .25-wide body stays outside the actual hopper block cell,
        // entirely inside the native SUCK_AABB. No collision inside callback.
        if(velocity.x()!=0||velocity.y()!=0||velocity.z()!=0||!(position.x()>pos.x()+.125&&position.x()<pos.x()+.875&&position.z()>pos.z()+.125&&position.z()<pos.z()+.875&&
                position.y()>pos.y()+1.0&&position.y()<pos.y()+1.75))throw new IOException("managed hopper item outside stationary suction box");
        var slotted=new LinkedHashMap<>(item.children());slotted.put("Slot",new ByteTag((byte)0));
        var value=ManagedHeatStation.canonicalStack(new CompoundTag(slotted),false);if(value==null)throw new IOException("managed hopper item stack not exact stock");
        return new HopperItemSource(uuid,pos,position,StockItemData.name(value.item()),value.count());
    }
    /** Native SUCK_AABB and item body geometry. The ordinary owner uses
     * the same predicate after resident movement and just before each row. */
    public static boolean hopperReach(calcite.game.BlockPos pos,calcite.game.Vec3 item){
        var body=new calcite.game.Aabb(item.x()-.125,item.y(),item.z()-.125,item.x()+.125,item.y()+.25,item.z()+.125);
        return body.intersects(new calcite.game.Aabb(pos.x(),pos.y()+.6875,pos.z(),pos.x()+1.,pos.y()+2.,pos.z()+1.));
    }
    public synchronized void prepareHopperRoster(Set<calcite.game.BlockPos> hoppers,Set<calcite.game.BlockPos> suction)throws IOException{
        active();if(timedTerrain==null||residentSteps!=0||hopperItems!=null||!hoppers.containsAll(suction))throw new IOException("managed hopper requires exact initial resident cut");
        var selected=new LinkedHashMap<calcite.game.BlockPos,HopperItemSource>();
        for(var at:allowed)for(var row:entityStore.read(at).entities()){
            var pos=hopperVector(row.children().get("Pos"));
            var reachable=hoppers.stream().filter(hopper->hopperReach(hopper,pos)).toList();
            if(reachable.isEmpty()&&campfireTotals!=null&&plainCampfireItem(row)!=null)continue;
            if(reachable.size()!=1||!suction.contains(reachable.getFirst()))throw new IOException("managed hopper cannot admit resident pickup or entity containers outside exact suction");
            var hopper=reachable.getFirst();var source=hopperItem(row,hopper);
            if(((ShortTag)row.children().get("Age")).value()>=5900||selected.values().stream().anyMatch(other->
                    Math.abs(other.position().x()-source.position().x())<2&&Math.abs(other.position().y()-source.position().y())<2&&Math.abs(other.position().z()-source.position().z())<2)||
                    selected.putIfAbsent(hopper,source)!=null)throw new IOException("managed hopper suction needs isolated nonexpiring residents");
        }
        hopperItems=selected;
    }
    public synchronized Optional<HopperItemSource> hopperItemSource(calcite.game.BlockPos pos)throws IOException{
        active();if(hopperItems==null)throw new IOException("managed hopper roster not prepared");return Optional.ofNullable(hopperItems.get(pos)).filter(s->s.count()>0);
    }
    public synchronized void beginHopperSuction(HopperItemSource source,int moved,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick||hopperItems==null||!source.equals(hopperItems.get(source.hopper()))||pendingSuction!=null||moved<1||moved>source.count())
            throw new IOException("managed hopper item source differs");
        timedTerrain.beginSuction(source.hopper(),source.item(),moved);pendingSuction=source;pendingSuctionCount=moved;
    }
    public synchronized void completedHopperSuction(HopperItemSource source,int moved,long time)throws IOException{
        active();if(time!=residentTick||!source.equals(pendingSuction)||pendingSuctionCount!=moved)throw new IOException("managed hopper item publication differs");
        timedTerrain.completedSuction(source.hopper(),source.item(),moved);
        if(campfireTotals!=null){
            int remaining=campfireTotals.getOrDefault(source.item(),0)-moved;
            if(remaining<0)throw new IOException("managed joint item conservation underflow");
            if(remaining==0)campfireTotals.remove(source.item());else campfireTotals.put(source.item(),remaining);
        }
        hopperItems.put(source.hopper(),new HopperItemSource(source.uuid(),source.hopper(),source.position(),source.item(),source.count()-moved));
        pendingSuction=null;pendingSuctionCount=0;
    }
    private Map<ChunkPos,byte[]> itemImages(Map<ChunkPos,byte[]> images)throws IOException{
        var physical=new LinkedHashMap<>(physicalRows(folder.resolve("entities"),center,allowed));
        for(var row:images.entrySet()){if(row.getValue()==null)physical.remove(row.getKey());else physical.put(row.getKey(),AnvilCompression.DEFLATE.decompress(row.getValue()));}
        return physical;
    }
    private List<CompoundTag> itemRows(ChunkPos at,byte[] image)throws IOException{
        var decoded=calcite.wire.NbtCodec.readNamed(image,calcite.wire.NbtCodec.DEFAULT_LIMITS).tag();
        if(!(decoded instanceof CompoundTag root))throw new IOException("managed item entity image not compound");
        var actual=EntityChunkData.readCurrent(at,root);
        if(actual.placement()!=EntityChunkData.Placement.RIGHT||!actual.diagnostics().isEmpty())throw new IOException("managed item entity image invalid");
        return actual.entities();
    }
    /** One physical item-sidecar pass for the mixed native BE phase. Exact
     * stationary suction UUIDs remain independent of the recipe output totals;
     * the latter account for the very same item only once. */
    private void validateManagedItemImages(Map<ChunkPos,byte[]> images)throws IOException{
        if(hopperItems==null&&campfireTotals==null)return;
        if(pendingSuction!=null||!pendingCampfireDrops.isEmpty())throw new IOException("managed item publication not completed");
        var expected=new HashMap<UUID,HopperItemSource>();var selected=new HashSet<UUID>();
        if(hopperItems!=null)for(var source:hopperItems.values()){
            selected.add(source.uuid());if(source.count()>0)expected.put(source.uuid(),source);
        }
        var totals=new HashMap<String,Integer>();
        for(var column:itemImages(images).entrySet())for(var row:itemRows(column.getKey(),column.getValue())){
            var uuid=calcite.game.EntityUuids.read(row.children().get("UUID"));
            if(hopperItems!=null){
                var proof=expected.remove(uuid);
                if(proof!=null){if(!proof.equals(hopperItem(row,proof.hopper())))throw new IOException("managed hopper physical item conservation differs");}
                else if(campfireTotals==null||selected.contains(uuid)||plainCampfireItem(row)==null)throw new IOException("managed hopper physical item conservation differs");
            }
            if(campfireTotals!=null){
                String item=plainCampfireItem(row);if(item!=null)totals.merge(item,((IntTag)((CompoundTag)row.children().get("Item")).children().get("count")).value(),Integer::sum);
            }
        }
        if(!expected.isEmpty())throw new IOException("managed hopper item image omitted surviving body");
        if(campfireTotals!=null&&!campfireTotals.equals(totals))throw new IOException("managed campfire recipe/body conservation differs");
    }
    public synchronized void beginAdoptedHopper(calcite.game.BlockPos pos,Map<calcite.game.BlockPos,CompoundTag> rows,Set<ChunkPos> terrain,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed hopper row outside actual local turn");timedTerrain.beginHopper(pos,rows,terrain);
    }
    public synchronized void completedAdoptedHopper(calcite.game.BlockPos pos,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed hopper row owner absent");timedTerrain.completedHopper(pos);
    }
    private Map<String,Integer> campfireTotals;
    private List<String> pendingCampfireDrops=List.of();
    private static String plainCampfireItem(CompoundTag row)throws IOException{
        if(!new StringTag("minecraft:item").equals(row.children().get("id")))return null;
        if(!(row.children().get("Item") instanceof CompoundTag item)||!item.children().keySet().equals(Set.of("id","count")))throw new IOException("managed campfire item conservation requires plain stock stack");
        var f=new LinkedHashMap<>(item.children());f.put("Slot",new ByteTag((byte)0));var stack=ManagedHeatStation.canonicalStack(new CompoundTag(f),false);
        if(stack==null)throw new IOException("managed campfire item stack not canonical");return StockItemData.name(stack.item());
    }
    private Map<String,Integer> campfireCounts()throws IOException{
        var totals=new HashMap<String,Integer>();
        for(var column:itemImages(Map.of()).entrySet())for(var row:itemRows(column.getKey(),column.getValue())){
            String item=plainCampfireItem(row);if(item!=null)totals.merge(item,((IntTag)((CompoundTag)row.children().get("Item")).children().get("count")).value(),Integer::sum);
        }
        return totals;
    }
    public synchronized void prepareCampfireRoster()throws IOException{
        active();if(!campfireMode()||residentSteps!=0||campfireTotals!=null||hopperItems!=null)throw new IOException("managed campfire requires initial item conservation cut before hopper selection");
        campfireTotals=campfireCounts();
    }
    public synchronized void beginAdoptedCampfire(calcite.game.BlockPos pos,CompoundTag source,CompoundTag expected,Set<ChunkPos> terrain,List<String> outputs,List<CompoundTag> bodies,long time)throws IOException{
        active();if(!campfireMode()||time!=residentTick||campfireTotals==null||!pendingCampfireDrops.isEmpty()||outputs.size()!=bodies.size()||outputs.size()>4)
            throw new IOException("managed campfire row outside actual local turn");
        var emitted=new ArrayList<String>();var uuids=new HashSet<UUID>();
        for(var row:bodies){
            String item=plainCampfireItem(row);var id=calcite.game.EntityUuids.read(row.children().get("UUID"));
            if(item==null||id==null||!uuids.add(id)||!new IntTag(1).equals(((CompoundTag)row.children().get("Item")).children().get("count"))||
                    !new ShortTag((short)0).equals(row.children().get("Age"))||!new ShortTag((short)0).equals(row.children().get("PickupDelay")))
                throw new IOException("managed campfire output body differs");
            emitted.add(item);
        }
        if(!emitted.equals(outputs))throw new IOException("managed campfire result and body reservation differ");
        timedTerrain.beginCampfire(pos,source,expected,terrain);pendingCampfireDrops=List.copyOf(outputs);
    }
    public synchronized void completedAdoptedCampfire(calcite.game.BlockPos pos,long time)throws IOException{
        active();if(!campfireMode()||time!=residentTick)throw new IOException("managed campfire owner absent");timedTerrain.completedCampfire(pos);
        for(var item:pendingCampfireDrops)campfireTotals.merge(item,1,Integer::sum);pendingCampfireDrops=List.of();
    }
    public synchronized void beginAdoptedJukebox(calcite.game.BlockPos pos,CompoundTag source,Set<ChunkPos> terrain,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed jukebox outside actual local turn");timedTerrain.beginJukebox(pos,source,terrain);
    }
    public synchronized void completedAdoptedJukebox(calcite.game.BlockPos pos,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed jukebox row owner absent");timedTerrain.completedJukebox(pos);
    }
    public synchronized void beginAdoptedStation(calcite.game.BlockPos pos,CompoundTag source,Set<ChunkPos> terrain,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed station row outside actual local turn");
        timedTerrain.beginStation(pos,source,terrain);
    }
    public synchronized void completedAdoptedStation(calcite.game.BlockPos pos,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed station row owner absent");timedTerrain.completedStation(pos);
    }
    public synchronized void beginAdoptedDaylight(calcite.game.BlockPos pos,Set<ChunkPos> terrain,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick||time%20!=0||localClocks==null)throw new IOException("managed daylight row outside local clock turn");
        timedTerrain.beginDaylight(pos,terrain);
    }
    public synchronized void completedAdoptedDaylight(calcite.game.BlockPos pos,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed daylight row owner absent");
        timedTerrain.completedDaylight(pos);
    }
    public synchronized void acceptedAdoptedSchedule(boolean fluid,calcite.game.ScheduledBlockTicks.Tick tick,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed scheduled turn owner absent");timedTerrain.scheduled(fluid,tick,time);
    }
    public synchronized void completedAdoptedCallback(Due due,long time)throws IOException{
        active();if(timedTerrain==null||time!=residentTick)throw new IOException("managed scheduled turn owner absent");timedTerrain.completedCallback(due);
    }
    public synchronized void adoptedUnpack(calcite.game.BlockPos.ChunkPos pos,long time)throws IOException{
        active();if(timedTerrain==null)throw new IOException("adopted terrain owner absent");timedTerrain.unpacked(new ChunkPos(pos.x(),pos.z()),time);
    }
    public synchronized void stageAdoptedQueues(calcite.game.BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long time)throws IOException{
        active();try{if(timedTerrain==null||time!=residentTick)throw new IOException("adopted terrain owner time differs");timedTerrain.stage(new ChunkPos(pos.x(),pos.z()),queues,time);}
        catch(IOException|RuntimeException failure){failed=true;throw failure;}
    }
    public boolean residentMode(){return resident;}
    public Set<ChunkPos> residentCenters(){return centers;}
    public boolean ordinaryMode(){return ordinaryLedger!=null;}
    public boolean hostileMode(){return hostileMode;}
    public boolean slimeMode(){return slimeMode;}
    public synchronized Optional<SavedWorldClocks> localClocks(){return Optional.ofNullable(localClocks);}
    /** Native set_plugin_world_time on the already adopted stock Overworld's
     * named local clock, never a shared bank / arbitrary state replacement. */
    public synchronized SavedWorldClocks setOwnTime(String defaultClock,SavedWorldClocks before,int ticks)throws IOException{
        active();
        if(timedTerrain==null||ordinaryLedger==null||ticks<0||localClocks==null||
                !"minecraft:overworld".equals(defaultClock)||!generator.dimensionType().equals(defaultClock)||
                !localClocks.clocks().equals(before.clocks()))
            throw new IOException("private managed set-time has no current adopted clock owner");
        clockImage.verify();ordinaryLedger.verifySource();
        localClocks=localClocks.withTime(defaultClock,ticks,true);explicitLocalTime=true;
        return localClocks;
    }
    public synchronized void verifyOwnOverrides(PreparedWorldBorder.Settings before)throws IOException{
        active();
        if(timedTerrain==null||ordinaryLedger==null||persistedLocal==null||!liveBorder.settings().equals(before))
            throw new IOException("private adopted local state owner differs");
        clockImage.verify();ordinaryLedger.verifySource();
    }
    public synchronized void setOwnPvp(PreparedWorldBorder.Settings before,boolean enabled)throws IOException{
        verifyOwnOverrides(before);liveBorder.setPvp(enabled);localSettingsEdits.put("pvp",new ByteTag((byte)(enabled?1:0)));
    }
    public synchronized void setOwnSpawning(PreparedWorldBorder.Settings before,boolean enabled)throws IOException{
        verifyOwnOverrides(before);if(enabled)throw new IOException("positive spawning has no adopted resident owner");
        liveBorder.setSpawning(false);localSettingsEdits.put("spawning",new ByteTag((byte)0));
    }
    public synchronized void setOwnDifficulty(PreparedWorldBorder.Settings before,calcite.wire.PlayJoinPackets.Difficulty wanted,boolean hardcore)throws IOException{
        verifyOwnOverrides(before);var effective=hardcore?calcite.wire.PlayJoinPackets.Difficulty.HARD:Objects.requireNonNull(wanted);
        liveBorder.restoreDifficulty(effective);localSettingsEdits.put("difficulty",new ByteTag((byte)effective.ordinal()));
    }
    public synchronized Optional<PreparedOverworldEnvironment.Weather> initialOwnWeather()throws IOException{
        active();if(timedTerrain==null||persistedLocal==null)throw new IOException("private weather owner absent");
        return persistedLocal.withSettings(localSettingsEdits).weather();
    }
    public synchronized void setOwnFrozenWeather(PreparedWorldBorder.Settings before,int duration,boolean raining)throws IOException{
        verifyOwnOverrides(before);if(duration<=0)throw new IOException("nonpositive frozen weather timer");
        if(raining||initialOwnWeather().map(w->w.raining()).orElse(false))
            requireRainScope(region,folder.resolve("entities"),center,allowed);
        localSettingsEdits.put("weather",persistedLocal.withSettings(localSettingsEdits).frozenWeather(duration,raining));
    }
    // Every owned FULL dependency must remain inside both endpoint
    // rectangles, so no new collision/damage/demand or resident owner is
    // needed when the local geometry changes. A convex lerp stays inside.
    private void containsHalo(calcite.game.BlockRaycast.Border bounds)throws IOException{
        for(var at:allowed){
            double x=(long)at.x()*16,z=(long)at.z()*16;
            if(bounds.west()>x-1||bounds.east()<x+17||bounds.north()>z-1||bounds.south()<z+17)
                throw new IOException("private border would intersect owned FULL halo");
        }
    }
    private void proposedHalo(double x,double z,double size)throws IOException{
        var s=liveBorder.settings();var projection=new PreparedWorldBorder(new PreparedWorldBorder.Settings(x,z,s.damagePerBlock(),s.safeZone(),
                s.warningBlocks(),s.warningTime(),size,0,size,s.pvp(),s.spawning(),s.difficulty()),29_999_984);
        containsHalo(projection.bounds());
    }
    private void upgradeBorderOwner()throws IOException{
        if(borderStateOwner)return;
        // Explicit v2 -> v3 CAS only at a valid typed mutation. Old static
        // or moving receipts remain supported without any rewrite otherwise.
        persistedLocal.canonicalBorder();ordinaryLedger.verifySource();clockImage.verify();
        String old=new String(identity,StandardCharsets.US_ASCII);
        int marker=old.indexOf("\nsaved overworld v2\n");
        if(marker<0||!Arrays.equals(identity,ManagedRealmRollback.read(receipt)))throw new IOException("private border receipt changed");
        byte[] next=(old.substring(0,marker)+"\nsaved overworld v3\nlocal-border-v3 "+ManagedResidentBank.digest(persistedLocal.adoptionBorderBasis())+"\n").getBytes(StandardCharsets.US_ASCII);
        var temp=receipt.resolveSibling(receipt.getFileName()+".prepare-"+UUID.randomUUID());
        ManagedRealmRollback.durable(temp,next);
        try{
            Files.move(temp,receipt,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            RescueFilesystem.syncDirectory(receipt.getParent());
            identity=next;borderStateOwner=true;
        }catch(IOException failure){failed=true;throw failure;}
    }
    public synchronized void setOwnBorderSize(PreparedWorldBorder.Settings before,double diameter,int ticks)throws IOException{
        verifyOwnOverrides(before);
        if(!Double.isFinite(diameter)||diameter<1||diameter>PreparedWorldBorder.MAX_SIZE||ticks<0)throw new IOException("invalid private border size or duration");
        containsHalo(liveBorder.bounds());proposedHalo(before.x(),before.z(),Math.min(before.size(),diameter));
        upgradeBorderOwner();liveBorder.setNativeLocalSize(diameter,ticks);
    }
    public synchronized void setOwnBorderCenter(PreparedWorldBorder.Settings before,double x,double z)throws IOException{
        verifyOwnOverrides(before);
        if(!Double.isFinite(x)||!Double.isFinite(z)||Math.abs(x)>PreparedWorldBorder.MAX_CENTER||Math.abs(z)>PreparedWorldBorder.MAX_CENTER)throw new IOException("invalid private border center");
        var bounds=liveBorder.bounds();double dx=x-before.x(),dz=z-before.z();
        containsHalo(bounds);containsHalo(new calcite.game.BlockRaycast.Border(bounds.west()+dx,bounds.north()+dz,bounds.east()+dx,bounds.south()+dz));
        proposedHalo(x,z,Math.min(before.size(),before.target()));
        upgradeBorderOwner();liveBorder.setCenter(x,z);
    }
    /** The actual local timeline has advanced before its body turn. */
    public synchronized void acceptResidentClock(long gameTime,SavedWorldClocks advanced,boolean advanceTime)throws IOException{
        active();if(!resident)throw new IOException("resident clock owner absent");
        if((borderMode||borderStateOwner)&&residentSteps>=120)throw new IOException("private moving border exceeds one drained turn budget");
        if(localClocks!=null){
            var expected=localClocks.tick(true,advanceTime);
            if(!expected.clocks().equals(advanced.clocks()))throw new IOException("private local clock step differs");
            localClocks=advanced;
        }
        liveBorder.tick();residentSteps++;residentTick=gameTime;rescue.tick(gameTime);
    }
    public ItemEntityAnvil entityStore()throws IOException{
        active();if(!resident)throw new IOException("private runtime has no entity owner");return entityStore;
    }
    public synchronized void fence(){failed=true;}

    public StockWorldGeneration generator(){return generator;}
    public boolean overworldPregen(){return emptyFarm!=null;}
    public boolean farmPregen(){return farm;}
    public synchronized calcite.runtime.StockSpawnSettings farmSettings()throws IOException{
        active();if(!farm)throw new IOException("private initial farm source absent");return emptyFarm;
    }
    public synchronized ItemEntityAnvil farmStore()throws IOException{
        active();if(!farm)throw new IOException("private initial farm detached storage absent");return entityStore;
    }
    @Override public boolean requiresGeneratedFarmProof(){return farm;}

    public synchronized void verifyQuery()throws IOException{active();}
    /** Exact loaded and physical current FULL pose evidence. This is not a
     * player ticket or a general world lookup; it is bound to this lease
     * before any private resident turn or managed terrain mutation. */
    public static final class PoseCut {
        private final ManagedRuntimeLease owner;
        private final Map<ChunkPos,String> digests;
        private final Map<ChunkPos,Optional<String>> entityDigests;
        private final long age;
        private PoseCut(ManagedRuntimeLease owner,Map<ChunkPos,String> digests,Map<ChunkPos,Optional<String>> entityDigests,long age){this.owner=owner;this.digests=Map.copyOf(digests);this.entityDigests=Map.copyOf(entityDigests);this.age=age;}
    }
    public synchronized PoseCut capturePoseCut(Map<ChunkPos,ChunkNbtDocument> held)throws IOException{
        active();if(timedTerrain==null||residentSteps!=0||!held.keySet().equals(allowed))
            throw new IOException("managed pose requires the unchanged exact resident view union");
        var physical=physicalRows(region,center,allowed);var digests=new LinkedHashMap<ChunkPos,String>();var entities=new LinkedHashMap<ChunkPos,Optional<String>>();
        for(var row:held.entrySet()){
            byte[] bytes=physical.get(row.getKey());if(bytes==null||!row.getKey().equals(row.getValue().position())||!Arrays.equals(bytes,row.getValue().bytes()))
                throw new IOException("managed pose FULL differs from exact physical source");digests.put(row.getKey(),hash(bytes));
            var bodies=entityStore.read(row.getKey());if(!bodies.entities().isEmpty())throw new IOException("managed local pose cut contains saved residents");entities.put(row.getKey(),bodies.digest());
        }
        return new PoseCut(this,digests,entities,residentTick);
    }
    public synchronized void verifyPoseCut(PoseCut cut,Map<ChunkPos,ChunkNbtDocument> held)throws IOException{
        if(cut==null||cut.owner!=this||cut.age!=residentTick)throw new IOException("foreign or stale managed pose cut");
        var current=capturePoseCut(held);if(!current.digests.equals(cut.digests)||!current.entityDigests.equals(cut.entityDigests))throw new IOException("managed physical pose cut changed");
    }
    /** A paused PREGEN unload may ask the queue owner for its saved rows.
     * No normal simulation ran: retain the exact physical generated bytes,
     * but only after the actual queue projection matches the saved source. */
    public synchronized void verifyPausedQueues(calcite.game.BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues)throws IOException{
        active();var at=new ChunkPos(pos.x(),pos.z());
        if(emptyFarm==null||!allowed.contains(at))throw new IOException("foreign private paused generated queues");
        byte[] raw=physical(region,at);
        if(raw==null||!ticks.read(at,ChunkNbtDocument.read(raw).tag()).equals(queues))
            throw new IOException("private paused generated queue projection differs");
    }
    public ChunkPos center(){return center;}
    public SavedChunkTicks ticks(){return ticks;}
    /** Each private world receives its own actual owner. The lease retains
     * an independent expected timeline, not a publicly mutable live handle. */
    public PreparedWorldBorder border()throws IOException{
        return persistedLocal==null?new PreparedWorldBorder(PreparedWorldBorder.Settings.defaults(),29_999_984):persistedLocal.border();
    }
    public synchronized void acceptResidentBorder(PreparedWorldBorder.Settings actual)throws IOException{
        active();if(!resident||!liveBorder.settings().equals(actual))throw new IOException("private actual border step differs from its native timeline");
    }
    private boolean localChanged(){return localClocks!=null&&(!localClocks.clocks().equals(persistedLocal.clocks().clocks())||
            (borderStateOwner?!persistedLocal.geometryEquals(liveBorder):borderMode&&!persistedLocal.motionEquals(liveBorder))||!localSettingsEdits.isEmpty());}
    private CompoundTag localPayload()throws IOException{
        var source=persistedLocal.withSettings(localSettingsEdits);
        return borderStateOwner?source.withBorder(localClocks,liveBorder):borderMode?source.with(localClocks,liveBorder,residentSteps):source.with(localClocks);
    }
    void witness(Cut cut){witness=cut;}
    void residentWitness(Cut cut){residentWitness=cut;}
    private void active()throws IOException{
        if(closed||failed||!lock.isValid()||rescue.failure()!=null)throw new IOException("managed runtime owner closed or fenced");
        exactShape(root,folder,descriptor,resident,farm);
        if(!Arrays.equals(identity,ManagedRealmRollback.read(receipt)))throw new IOException("managed runtime receipt changed");
    }
    @Override public synchronized Optional<TicketedStockChunks.BorderProbe> borderProbe(){
        return Optional.of(at->{synchronized(this){active();return !allowed.contains(at)||physical(region,at)==null;}});
    }
    private void verifyFarmPhysical(byte[] terrain)throws IOException{
        if(!farm)return;
        byte[] entity=physicalRows(folder.resolve("entities"),center,allowed).get(center);var base=farmBase(identity);
        if(Arrays.equals(identity,base)){
            if(terrain!=null||entity!=null)throw new IOException("unsealed private farm physical pair");
        }else if(!Arrays.equals(identity,farmIdentity(base,terrain,entity)))throw new IOException("private farm paired physical image changed");
    }
    @Override public synchronized List<ChunkNbtDocument> neighbors(ChunkPos position)throws IOException{
        active();var out=new ArrayList<ChunkNbtDocument>();var rows=physicalRows(region,center,allowed);
        verifyFarmPhysical(rows.get(center));
        for(var row:rows.entrySet())out.add(full(row.getValue(),row.getKey(),bounds,ticks,emptyFarm,generator.seed(),timedTerrain!=null,farm));
        return out;
    }
    @Override public synchronized Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
        active();if(!allowed.contains(at))return Optional.empty();byte[] row=physical(region,at);verifyFarmPhysical(row);
        if(row==null)return Optional.empty();var doc=full(row,at,bounds,ticks,emptyFarm,generator.seed(),timedTerrain!=null,farm);
        return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(doc,bounds).packet(),ticks.read(at,doc.tag()),doc));
    }
    @Override public synchronized Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated body,AtomicBoolean permitted)throws IOException{
        return publishForTicket(at,body,permitted,unused->{});
    }
    @Override public synchronized Optional<FreshStockLighting.Full> publishForTicket(ChunkPos at,FreshStockLighting.Generated body,
            AtomicBoolean permitted,java.util.function.Consumer<Boolean> origin)throws IOException{
        active();if(!permitted.get())return Optional.empty();
        if(farm)throw new IOException("private farm publication requires actual source proof");
        if(!allowed.contains(at))throw new IOException("managed runtime ticket outside exact owned center");
        var existing=load(at);if(existing.isPresent()){origin.accept(false);return existing;}
        if(timedTerrain!=null)throw new IOException("adopted managed owner cannot generate missing terrain");
        if(!body.entities().isEmpty()||!body.pois().isEmpty())throw new IOException("managed runtime generation requires unsupported sidecars");
        var doc=full(body.document().bytes(),at,bounds,ticks,emptyFarm,generator.seed(),timedTerrain!=null);
        var compressed=AnvilCompression.DEFLATE.compress(doc.bytes());
        if(compressed.length>900000)throw new IOException("managed runtime terrain exceeds inline owner");
        long time=RescueJournalPlan.terrainTime(at,doc.tag().children());
        try{
            rescue.managedTerrainBatch(region,List.of(new StockWorldRescue.TerrainImage(at,doc.tag(),compressed)),time);
            appended=true;
            if(witness!=null)witness.appended();
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){
                if(file.hasChunk(at)||!file.diagnostics().isEmpty())throw new IOException("managed runtime region changed before publication");
                file.writePreflightCompressed(at,compressed,AnvilCompression.DEFLATE,(int)java.time.Instant.now().getEpochSecond());
                file.force();
            }
            RescueFilesystem.syncDirectory(region);
            if(!Arrays.equals(doc.bytes(),physical(region,at)))throw new IOException("managed runtime physical body differs");
            origin.accept(true);return load(at);
        }catch(IOException|RuntimeException failure){failed=true;throw failure;}
    }
    @Override public synchronized Optional<FreshStockLighting.Full> publishGeneratedFarm(ChunkPos at,FreshStockLighting.Generated body,
            TicketedStockChunks.FarmPublication proof,AtomicBoolean permitted,java.util.function.Consumer<Boolean> origin,
            List<StockWorldGeneration.LateDecoration> late)throws IOException{
        active();if(!permitted.get())return Optional.empty();
        if(!farm||!center.equals(at)||!late.isEmpty()||!body.pois().isEmpty()||proof==null||!proof.claim(generator,at,body))
            throw new IOException("private farm publication lacks exact source and constructor proof");
        var existing=load(at);if(existing.isPresent()){origin.accept(false);return existing;}
        var doc=full(body.document().bytes(),at,bounds,ticks,emptyFarm,generator.seed(),false,true);
        byte[] terrain=doc.bytes(),entity=body.entities().isEmpty()?null:calcite.wire.NbtCodec.writeNamed(new calcite.wire.NbtCodec.Named("",EntityChunkData.writeCurrent(at,body.entities())));
        farmEntities(entity,at,bounds);
        byte[] compressed=AnvilCompression.DEFLATE.compress(terrain),entityDeflate=entity==null?null:AnvilCompression.DEFLATE.compress(entity);
        if(compressed.length>900000||entityDeflate!=null&&entityDeflate.length>900000)throw new IOException("private farm sidecar exceeds inline owner");
        active();verifyFarmPhysical(physicalRows(region,center,allowed).get(center));
        if(!permitted.get())return Optional.empty();
        try{
            if(entity==null)rescue.managedTerrainBatch(region,List.of(new StockWorldRescue.TerrainImage(at,doc.tag(),compressed)),RescueJournalPlan.terrainTime(at,doc.tag().children()));
            else rescue.finishProto("dimensions/"+name.replace(':','/'),at,doc.tag(),compressed,entityDeflate);
            appended=true;if(witness!=null)witness.appended();
            int time=(int)java.time.Instant.now().getEpochSecond();
            writeFarmSlot(region,at,compressed,time);
            if(entityDeflate!=null)writeFarmSlot(folder.resolve("entities"),at,entityDeflate,time);
            if(!Arrays.equals(terrain,physicalRows(region,center,allowed).get(center))||!Arrays.equals(entity,physicalRows(folder.resolve("entities"),center,allowed).get(center)))
                throw new IOException("private farm physical pair differs");
            var next=farmIdentity(farmBase(identity),terrain,entity);replaceFarmIdentity(receipt,identity,next);identity=next;
            origin.accept(true);return load(at);
        }catch(IOException|RuntimeException failure){failed=true;throw failure;}
    }
    private static void writeFarmSlot(Path folder,ChunkPos at,byte[] compressed,int time)throws IOException{
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            if(file.hasChunk(at)||!file.diagnostics().isEmpty())throw new IOException("private farm region changed before publication");
            file.writePreflightCompressed(at,compressed,AnvilCompression.DEFLATE,time);file.force();
        }
        RescueFilesystem.syncDirectory(folder);
    }
    @Override public synchronized void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
        active();if(!allowed.contains(at)||!permitted.get())throw new IOException("managed runtime save outside exact held lease");
        if(Arrays.equals(before.bytes(),after.bytes()))return;
        if(timedTerrain==null)throw new IOException("managed runtime does not admit mutable gameplay");
        timedTerrain.edit(at,before,after);
    }
    @Override public synchronized void saveLighting(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
        if(timedTerrain==null){save(at,before,after,permitted);return;}
        active();if(!allowed.contains(at)||!permitted.get())throw new IOException("managed lighting outside exact held lease");
        if(Arrays.equals(before.bytes(),after.bytes()))return;
        timedTerrain.reconcileLighting(at,before,after);
    }
    @Override public synchronized void close()throws IOException{
        if(closed)return;
        try(rescue){
            if(farm&&!failed)verifyFarmPhysical(physicalRows(region,center,allowed).get(center));
            if(!failed&&ordinaryLedger!=null)checkpointOrdinary(Map.of());
            if(failed||!lock.isValid()||appended&&!rescue.finishFullSave(lock))throw new IOException("managed runtime journal retained after incomplete drain");
            if(ordinaryLedger!=null)ordinaryLedger.retire();
        }finally{closed=true;release.run();}
    }
}
