package calcite.runtime;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.HistoricalModernData;
import calcite.world.MetadataPublication;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.GZIPOutputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.*;

/**
 * Read/write the current-version players/data/<verified UUID>.dat format. Does no networking or
 * data fixing. Call on a storage lane; callers must serialize the load and save of one UUID before
 * letting that player reconnect. The synchronized methods also make one store instance serial.
 */
public final class PlayerSaveFiles {
    public static final int VERSION=MinecraftProtocol.DATA_VERSION;
    private static final int RAW_LIMIT=8<<20,COMPRESSED_LIMIT=RAW_LIMIT+64*1024;
    private static final DateTimeFormatter BACKUP=DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss",Locale.ROOT);
    private final Path folder;
    private final Clock time;
    private final boolean readOnly;
    private final PlayerInventoryStorage<calcite.wire.ScalarItemStacks.Stack> stockInventory;

    public enum From { CURRENT, PREVIOUS }
    public record Loaded(CompoundTag data,From from,Optional<IOException> currentWarning){}
    public static final class VersionMismatch extends IOException {
        private static final long serialVersionUID=1L;
        public VersionMismatch(int got){super("player data version "+got+" is not supported; expected "+VERSION);}
    }

    public PlayerSaveFiles(Path folder,Clock time)throws IOException {
        this(folder,time,false);
    }
    /** Bootstrap reader: no player folder creation, corruption backup, upgrade or save. */
    public static PlayerSaveFiles readOnly(Path folder)throws IOException {
        return new PlayerSaveFiles(folder,Clock.systemUTC(),true);
    }
    private PlayerSaveFiles(Path folder,Clock time,boolean readOnly)throws IOException {
        this.folder=Objects.requireNonNull(folder).toAbsolutePath().normalize();
        this.time=Objects.requireNonNull(time);this.readOnly=readOnly;
        this.stockInventory=PlayerInventoryStorage.stock(this);
        if(!readOnly)createDirectoriesDurably(this.folder);
        try {
            if(!Files.readAttributes(this.folder,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                throw new IOException("player data folder is not a directory");
        } catch(NoSuchFileException missing) {
            if(!readOnly)throw missing;
        }
    }
    /** The ordinary stock persistence owner is fixed for this store, including
     * the pure snapshot encoder used by SavedWorldStart. */
    public PlayerInventoryStorage<calcite.wire.ScalarItemStacks.Stack> stockInventory(){return stockInventory;}

    /** Explicit detached named storage for an immutable typed registry. It is
     * not the live admission path; ordinary stock remains the store default. */
    public PlayerInventoryStorage<calcite.world.DeclaredItemSave.NamedStack> declaredInventory(
            calcite.plugin.TypedItemEntityRegistry registry){
        return PlayerInventoryStorage.declared(this,registry);
    }

    /** Fresh player folders must be durable before acknowledging the first player rename. */
    private static void createDirectoriesDurably(Path folder)throws IOException{
        var missing=new ArrayList<Path>();
        for(Path at=folder;at!=null;at=at.getParent()){
            try{
                if(!Files.readAttributes(at,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                    throw new IOException("player data requires a real directory: "+at.getFileName());
                break;
            }catch(NoSuchFileException absent){missing.add(at);}
        }
        for(int i=missing.size()-1;i>=0;i--){
            Path at=missing.get(i);
            try{Files.createDirectory(at);}
            catch(FileAlreadyExistsException raced){
                if(!Files.isDirectory(at,NOFOLLOW_LINKS))throw raced;
            }
            PlayerProgressFiles.syncDirectory(at.getParent());
        }
    }

    private Path file(UUID player,String suffix){return folder.resolve(Objects.requireNonNull(player)+suffix);}
    private static void regularIfPresent(Path p)throws IOException {
        try {
            if(!Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("expected a regular player file: "+p.getFileName());
        }catch(NoSuchFileException absent){}
    }

    /**
     * Fallback to .dat_old after a missing/broken primary; preserve a bounded copy of corruption.
     * A version mismatch is not corruption and cannot silently switch sources or create a new player.
     * If both files exist but cannot be decoded, fail closed instead of overwriting them on exit.
     */
    public synchronized Optional<Loaded> load(UUID player)throws IOException {
        Path primary=file(player,".dat"),old=file(player,".dat_old");
        IOException broken=null;
        regularIfPresent(primary);
        try{return Optional.of(new Loaded(read(primary),From.CURRENT,Optional.empty()));}
        catch(NoSuchFileException missing){}
        catch(VersionMismatch wrong){throw wrong;}
        catch(IOException bad){
            broken=bad;
            if(!readOnly)try{preserve(primary,file(player,"_corrupted_"+BACKUP.format(LocalDateTime.now(time))+".dat"));}
            catch(IOException backupFailed){bad.addSuppressed(backupFailed);}
        }
        regularIfPresent(old);
        try{return Optional.of(new Loaded(read(old),From.PREVIOUS,Optional.ofNullable(broken)));}
        catch(NoSuchFileException absent){if(broken==null)return Optional.empty();broken.addSuppressed(absent);throw broken;}
        catch(IOException unreadable){if(broken!=null)unreadable.addSuppressed(broken);throw unreadable;}
    }

    /** A destination UUID and its validated save bytes, with no filesystem state or permission. */
    public static final class PreparedSave {
        private final UUID player;
        private final byte[] compressed;

        private PreparedSave(UUID player,byte[] compressed) {
            this.player=player;
            this.compressed=compressed;
        }
        public byte[] bytes(){return compressed.clone();}
    }

    /** A fully converted player document and the exact original compressed source. */
    public static final class PreparedMigration {
        private final UUID player;
        private final byte[] source;
        private final CompoundTag data;
        private final PreparedSave replacement;
        private PreparedMigration(UUID player,byte[] source,CompoundTag data,PreparedSave replacement){
            this.player=player;this.source=source;this.data=data;this.replacement=replacement;
        }
        public CompoundTag data(){return data;}
    }

    /** Read and convert only the primary file. No files are changed by preparation. */
    public synchronized PreparedMigration prepareMigration(UUID player)throws IOException {
        var primary=file(player,".dat");
        regularIfPresent(primary);
        byte[] source=storedBytes(primary);
        var document=decodeNamed(source);
        var old=(CompoundTag)document.tag();
        var n=SavedPlayerPosition.number(old.children().get("DataVersion"));
        int version=n==null?-1:n.intValue();
        if(version<4769||version>=VERSION)throw new VersionMismatch(version);
        CompoundTag converted;
        try {
            var fields=new LinkedHashMap<>(HistoricalModernData.player(old,version,VERSION).children());
            fields.put("DataVersion",new IntTag(VERSION));
            converted=new CompoundTag(fields);
        }catch(IllegalArgumentException invalid){throw new IOException("player data conversion failed",invalid);}
        return new PreparedMigration(player,source,converted,prepare(player,converted,document.name()));
    }

    /** Publish under the world lease after admission checks. The previous file becomes .dat_old. */
    public synchronized void publishMigration(PreparedMigration migration,Runnable begins)throws IOException {
        ensureWritable();Objects.requireNonNull(migration);Objects.requireNonNull(begins);
        regularIfPresent(file(migration.player,".dat"));
        checkSaveTargets(migration.replacement);
        if(!Arrays.equals(migration.source,storedBytes(file(migration.player,".dat"))))
            throw new IOException("player source changed before migration publication");
        begins.run();
        publish(migration.replacement);
    }

    /** Validate and encode the exact snapshot before a coupled caller begins any disk writes. */
    public static PreparedSave prepare(UUID player,CompoundTag data)throws IOException {
        return prepare(player,data,"");
    }
    private static PreparedSave prepare(UUID player,CompoundTag data,String rootName)throws IOException {
        Objects.requireNonNull(player);
        requireVersion(Objects.requireNonNull(data));
        byte[] compressed=gzip(data,rootName);
        if(compressed.length>COMPRESSED_LIMIT)throw new IOException("compressed player save exceeds input limit");
        return new PreparedSave(player,compressed);
    }

    /** Decode an already prepared in-memory save through the bounded current
     * player-file reader, with no disk fallback. The caller must retain the
     * same world/UUID reservation; a prepared document conveys no admission. */
    public static CompoundTag readPrepared(UUID player,PreparedSave snapshot)throws IOException{
        if(!Objects.requireNonNull(player).equals(Objects.requireNonNull(snapshot).player))
            throw new IOException("prepared player document belongs to another UUID");
        var data=decodeCurrent(snapshot.compressed);
        requireCheckpointUuid(player,data);
        return data;
    }

    /** Immutable storage baseline. A live owner must hold its world lease and reserve this UUID. */
    public static final class CheckpointSource {
        private final Path folder;
        private final UUID player;
        private final String primary,previous,rootName;
        private CheckpointSource(Path folder,UUID player,String primary,String previous,String rootName){
            this.folder=folder;this.player=player;this.primary=primary;this.previous=previous;this.rootName=rootName;
        }
    }

    /** Detached, already encoded metadata and its exact source images, with no authority to publish. */
    public static final class PreparedCheckpoint {
        private final CheckpointSource source;
        private final PreparedSave save;
        private final String rootName;
        private PreparedCheckpoint(CheckpointSource source,PreparedSave save,String rootName){
            this.source=source;this.save=save;this.rootName=rootName;
        }
        public byte[] bytes(){return save.bytes();}
        public boolean belongsTo(Path folder,UUID id){return source.player.equals(id)&&source.folder.equals(folder.toAbsolutePath().normalize());}
    }

    public record CheckpointCapture(CheckpointSource source,Optional<CompoundTag> current) {}

    /** Capture a fresh or current primary, never a recovered-only, corrupt or outdated player. */
    public synchronized CheckpointCapture captureCheckpoint(UUID player)throws IOException{
        requireCheckpointDirectory(false);
        var current=checkpointImage(file(player,".dat"));
        var older=checkpointImage(file(player,".dat_old"));
        if(current==null){
            if(older!=null)throw new IOException("checkpoint cannot replace a recovered player file");
            return new CheckpointCapture(new CheckpointSource(folder,player,null,null,""),Optional.empty());
        }
        var named=decodeNamed(current.bytes());
        var data=(CompoundTag)named.tag();
        requireVersion(data);
        requireCheckpointUuid(player,data);
        return new CheckpointCapture(new CheckpointSource(folder,player,current.digest(),fingerprint(older),named.name()),Optional.of(data));
    }

    /** Read-only revalidation of both exact physical checkpoint before-images.
     * This conveys no write permission and is independent of the caller's
     * higher-level verified player/terrain reservation. */
    public synchronized void verifyCheckpoint(CheckpointSource source)throws IOException{
        Objects.requireNonNull(source);
        if(!folder.equals(source.folder))throw new IOException("checkpoint belongs to another player data folder");
        requireCheckpointDirectory(false);
        checkCheckpointSource(source,checkpointImage(file(source.player,".dat")),
                checkpointImage(file(source.player,".dat_old")));
    }

    /** Exact compressed before/after images for the declared coupled save
     * journal. Merely capturing them cannot publish a player file. */
    public record CoupledImages(UUID player,byte[] primary,byte[] previous,byte[] next,long modifiedSeconds,int modifiedNanos){
        public CoupledImages{
            Objects.requireNonNull(player);if(modifiedNanos<0||modifiedNanos>=1_000_000_000)throw new IllegalArgumentException("coupled timestamp");
            primary=primary.clone();previous=previous==null?null:previous.clone();next=next.clone();
        }
        @Override public byte[] primary(){return primary.clone();}
        @Override public byte[] previous(){return previous==null?null:previous.clone();}
        @Override public byte[] next(){return next.clone();}
    }
    public synchronized CoupledImages prepareCoupledImages(CheckpointSource source,CompoundTag next)throws IOException{
        verifyCheckpoint(source);
        var current=checkpointImage(file(source.player,".dat"));
        var previous=checkpointImage(file(source.player,".dat_old"));
        if(current==null)throw new IOException("coupled inventory requires current primary");
        checkCheckpointSource(source,current,previous);
        var ready=prepareCheckpoint(source,next);
        var stamp=current.modified().toInstant();
        return new CoupledImages(source.player,current.bytes(),previous==null?null:previous.bytes(),ready.bytes(),stamp.getEpochSecond(),stamp.getNano());
    }
    /** Unpublished-cut recovery checks both exact physical files without
     * writing either, even if the player's candidate user data is valid. */
    public synchronized void verifyUnpublishedCoupled(CoupledImages images)throws IOException{
        Objects.requireNonNull(images);requireCheckpointDirectory(false);
        var primary=checkpointImage(file(images.player,".dat"));
        var backup=checkpointImage(file(images.player,".dat_old"));
        if(primary==null||!Arrays.equals(primary.bytes(),images.primary())||
                !Arrays.equals(backup==null?null:backup.bytes(),images.previous()))
            throw new IOException("coupled player before-images changed");
    }

    private static boolean equalImage(CheckpointImage current,byte[] expected){
        return Arrays.equals(current==null?null:current.bytes(),expected);
    }
    public enum CoupledPhase { BEFORE,BACKUP_PUBLISHED,AFTER }
    /** The only player pairs this exact terrain-before-player transaction can
     * have produced. No tolerance for an unrelated primary or previous file. */
    public synchronized CoupledPhase coupledPhase(CoupledImages images)throws IOException{
        requireCheckpointDirectory(true);
        var primary=checkpointImage(file(images.player,".dat"));
        var previous=checkpointImage(file(images.player,".dat_old"));
        if(equalImage(primary,images.next())&&equalImage(previous,images.primary()))return CoupledPhase.AFTER;
        if(equalImage(primary,images.primary())){
            if(equalImage(previous,images.previous()))return CoupledPhase.BEFORE;
            if(equalImage(previous,images.primary()))return CoupledPhase.BACKUP_PUBLISHED;
        }
        throw new IOException("coupled player images are neither exact before, backup cut, nor after");
    }
    /** Re-derive the exact ordinary selected stack consumption; reject an
     * intent with a changed UUID, named root, pose, unrelated NBT or item. */
    public synchronized String validateCoupledConsumption(CoupledImages images,int defaultMode)throws IOException{
        var before=decodeNamed(images.primary());var after=decodeNamed(images.next());
        var old=(CompoundTag)before.tag();var next=(CompoundTag)after.tag();
        requireVersion(old);requireVersion(next);requireCheckpointUuid(images.player,old);requireCheckpointUuid(images.player,next);
        if(!before.name().equals(after.name()))throw new IOException("coupled player named root differs");
        var mode=SavedPlayerPosition.number(old.children().get("playerGameType"));
        var slot=SavedPlayerPosition.number(old.children().get("SelectedItemSlot"));
        int selected=slot==null?0:slot.intValue();
        if((mode==null?defaultMode:mode.intValue())!=0||selected<0||selected>8)
            throw new IOException("coupled player is not ordinary Survival source");
        var inventory=new StockPlayInventoryOwner(old,selected,()->true);
        var held=inventory.held();
        if(held==null||held.count()<1||held.count()>64||!held.patch().isEmpty())
            throw new IOException("coupled inventory source is not plain held item");
        String name=calcite.world.StockItemData.name(held.item());
        if(!name.equals("minecraft:stone")&&!name.equals("minecraft:dirt")||!inventory.consumeHeld(held))
            throw new IOException("coupled inventory consumption not supported");
        var expected=stockInventory.write(old,inventory.inventory(),selected);
        if(!expected.equals(next)||!Arrays.equals(prepare(images.player,expected,before.name()).bytes(),images.next()))
            throw new IOException("coupled player candidate differs from exact consumption");
        return name;
    }
    /** Bounded bare-hand dirt break: no tool or inventory mutation;
     * native successful harvest exhausts exactly .005F. */
    private static CompoundTag coupledDirtBreak(CompoundTag old,int defaultMode)throws IOException{
        var mode=SavedPlayerPosition.number(old.children().get("playerGameType"));
        var slot=SavedPlayerPosition.number(old.children().get("SelectedItemSlot"));
        int selected=slot==null?0:slot.intValue();
        if((mode==null?defaultMode:mode.intValue())!=0||selected<0||selected>8||
                new StockPlayInventoryOwner(old,selected,()->true).held()!=null)
            throw new IOException("coupled bare-hand dirt break requires empty selected Survival slot");
        var status=calcite.game.PlayerStatus.read(old,20F);
        float before=status.exhaustion();
        if(!Float.isFinite(before)||before<0||before>=40F)throw new IOException("coupled bare-hand break exhaustion outside supported cut");
        status.exhaust(.005F);
        var fields=new java.util.LinkedHashMap<>(old.children());
        fields.put("foodExhaustionLevel",new FloatTag(status.exhaustion()));
        return new CompoundTag(fields);
    }
    public synchronized CoupledImages prepareCoupledDirtBreak(CheckpointSource source,CompoundTag old,int defaultMode)throws IOException{
        return prepareCoupledImages(source,coupledDirtBreak(old,defaultMode));
    }
    public synchronized void validateCoupledDirtBreak(CoupledImages images,int defaultMode)throws IOException{
        var old=decodeNamed(images.primary());var next=decodeNamed(images.next());
        var before=(CompoundTag)old.tag();var after=(CompoundTag)next.tag();
        requireVersion(before);requireVersion(after);requireCheckpointUuid(images.player,before);requireCheckpointUuid(images.player,after);
        var expected=coupledDirtBreak(before,defaultMode);
        if(!old.name().equals(next.name())||!expected.equals(after)||
                !Arrays.equals(prepare(images.player,expected,old.name()).bytes(),images.next()))
            throw new IOException("coupled bare-hand break player differs from native exhaustion");
    }
    /** Only plain single vanilla wooden pickaxes with a remaining
     * durability point. No enchantment or arbitrary component grants. */
    static boolean coupledWoodPickaxe(calcite.wire.ScalarItemStacks.Stack held){
        if(held==null||held.count()!=1||!calcite.world.StockItemData.name(held.item()).equals("minecraft:wooden_pickaxe"))return false;
        var items=calcite.wire.ScalarItemStacks.builtin();var damage=calcite.wire.ScalarItemStacks.Component.DAMAGE;
        if(held.patch().size()>1||held.patch().stream().anyMatch(change->change.component()!=damage||
                !(change.value() instanceof calcite.wire.ScalarItemStacks.NumberValue)))return false;
        var max=items.effective(held,calcite.wire.ScalarItemStacks.Component.MAX_DAMAGE);
        var old=items.effective(held,damage);
        int used=old instanceof calcite.wire.ScalarItemStacks.NumberValue value?value.value():0;
        return max instanceof calcite.wire.ScalarItemStacks.NumberValue limit&&used>=0&&used<limit.value();
    }
    static boolean coupledWoodPickaxeLastUse(calcite.wire.ScalarItemStacks.Stack held){
        if(!coupledWoodPickaxe(held))return false;
        var items=calcite.wire.ScalarItemStacks.builtin();
        var used=items.effective(held,calcite.wire.ScalarItemStacks.Component.DAMAGE);
        int damage=used instanceof calcite.wire.ScalarItemStacks.NumberValue n?n.value():0;
        var max=(calcite.wire.ScalarItemStacks.NumberValue)items.effective(held,calcite.wire.ScalarItemStacks.Component.MAX_DAMAGE);
        return damage==max.value()-1;
    }
    private CompoundTag coupledStoneBreak(CompoundTag old,int defaultMode)throws IOException{
        var mode=SavedPlayerPosition.number(old.children().get("playerGameType"));
        var slot=SavedPlayerPosition.number(old.children().get("SelectedItemSlot"));
        int selected=slot==null?0:slot.intValue();
        if((mode==null?defaultMode:mode.intValue())!=0||selected<0||selected>8)
            throw new IOException("coupled stone break requires current Survival");
        var inventory=new StockPlayInventoryOwner(old,selected,()->true);var held=inventory.held();
        if(!coupledWoodPickaxe(held))throw new IOException("coupled stone break requires a plain wooden pickaxe");
        boolean last=coupledWoodPickaxeLastUse(held);inventory.wearMiningTool(held,1,true);
        var items=calcite.wire.ScalarItemStacks.builtin();var damage=calcite.wire.ScalarItemStacks.Component.DAMAGE;
        var original=items.effective(held,damage);int used=original instanceof calcite.wire.ScalarItemStacks.NumberValue value?value.value():0;
        var worn=inventory.held();
        if(last?worn!=null:worn==null||worn.item()!=held.item()||worn.count()!=1||
                !(items.effective(worn,damage) instanceof calcite.wire.ScalarItemStacks.NumberValue value)||value.value()!=used+1)
            throw new IOException("coupled wooden pickaxe did not wear or retire exactly once");
        var next=stockInventory.write(old,inventory.inventory(),selected);
        var status=calcite.game.PlayerStatus.read(old,20F);float before=status.exhaustion();
        if(!Float.isFinite(before)||before<0||before>=40F)throw new IOException("coupled stone break exhaustion outside supported cut");
        status.exhaust(.005F);var fields=new java.util.LinkedHashMap<>(next.children());
        fields.put("foodExhaustionLevel",new FloatTag(status.exhaustion()));return new CompoundTag(fields);
    }
    public synchronized CoupledImages prepareCoupledStoneBreak(CheckpointSource source,CompoundTag old,int defaultMode)throws IOException{
        return prepareCoupledImages(source,coupledStoneBreak(old,defaultMode));
    }
    /** Same sealed v3 break format; infer only the previously supported
     * empty-hand dirt or exact ordinary wooden-pickaxe stone family. */
    public synchronized String validateCoupledHarvest(CoupledImages images,int defaultMode)throws IOException{
        var old=decodeNamed(images.primary());var next=decodeNamed(images.next());
        var before=(CompoundTag)old.tag();var after=(CompoundTag)next.tag();
        requireVersion(before);requireVersion(after);requireCheckpointUuid(images.player,before);requireCheckpointUuid(images.player,after);
        var slot=SavedPlayerPosition.number(before.children().get("SelectedItemSlot"));int selected=slot==null?0:slot.intValue();
        if(selected<0||selected>8)throw new IOException("coupled harvest selected slot invalid");
        var held=new StockPlayInventoryOwner(before,selected,()->true).held();
        if(held==null){validateCoupledDirtBreak(images,defaultMode);return "minecraft:dirt";}
        var expected=coupledStoneBreak(before,defaultMode);
        if(!old.name().equals(next.name())||!expected.equals(after)||
                !Arrays.equals(prepare(images.player,expected,old.name()).bytes(),images.next()))
            throw new IOException("coupled stone break player differs from exact tool wear/exhaustion");
        return "minecraft:stone";
    }
    /** Call after the exact harvest images were validated; infer the
     * broken-tool statistic from the immutable prior selected stack. */
    public synchronized boolean coupledHarvestBreaksTool(CoupledImages images)throws IOException{
        var old=(CompoundTag)decodeNamed(images.primary()).tag();
        var slot=SavedPlayerPosition.number(old.children().get("SelectedItemSlot"));int selected=slot==null?0:slot.intValue();
        if(selected<0||selected>8)throw new IOException("coupled harvest selected slot invalid");
        return coupledWoodPickaxeLastUse(new StockPlayInventoryOwner(old,selected,()->true).held());
    }
    private CompoundTag coupledHarvestPickup(CompoundTag old,int defaultMode,String item)throws IOException{
        var mode=SavedPlayerPosition.number(old.children().get("playerGameType"));
        var slot=SavedPlayerPosition.number(old.children().get("SelectedItemSlot"));
        int selected=slot==null?0:slot.intValue();
        if((mode==null?defaultMode:mode.intValue())!=0||selected<0||selected>8)
            throw new IOException("coupled dirt pickup requires current Survival mode");
        var inventory=new StockPlayInventoryOwner(old,selected,()->true);
        if(!item.equals("minecraft:dirt")&&!calcite.world.DeclaredStockHarvest.supportedDrop(item))throw new IOException("unsupported coupled harvest pickup");
        var stack=new calcite.wire.ScalarItemStacks.Stack(calcite.world.StockItemData.id(item),1,List.of());
        if(LiveItemEntities.insertPickup(inventory.inventory(),selected,stack)!=0)
            throw new IOException("coupled dirt pickup has no destination");
        return stockInventory.write(old,inventory.inventory(),selected);
    }
    public synchronized CoupledImages prepareCoupledDirtPickup(CheckpointSource source,CompoundTag old,int defaultMode)throws IOException{
        return prepareCoupledImages(source,coupledHarvestPickup(old,defaultMode,"minecraft:dirt"));
    }
    public synchronized CoupledImages prepareCoupledCobblePickup(CheckpointSource source,CompoundTag old,int defaultMode)throws IOException{
        return prepareCoupledImages(source,coupledHarvestPickup(old,defaultMode,"minecraft:cobblestone"));
    }
    public synchronized CoupledImages prepareCoupledHarvestPickup(CheckpointSource source,CompoundTag old,int defaultMode,
            calcite.world.DeclaredStockHarvest family)throws IOException{
        return prepareCoupledImages(source,coupledHarvestPickup(old,defaultMode,Objects.requireNonNull(family).item()));
    }
    public synchronized void validateCoupledDirtPickup(CoupledImages images,int defaultMode)throws IOException{
        validateCoupledHarvestPickup(images,defaultMode,"minecraft:dirt");
    }
    public synchronized void validateCoupledHarvestPickup(CoupledImages images,int defaultMode,String item)throws IOException{
        var old=decodeNamed(images.primary());var next=decodeNamed(images.next());
        var before=(CompoundTag)old.tag();var after=(CompoundTag)next.tag();
        requireVersion(before);requireVersion(after);requireCheckpointUuid(images.player,before);requireCheckpointUuid(images.player,after);
        var expected=coupledHarvestPickup(before,defaultMode,item);
        if(!old.name().equals(next.name())||!expected.equals(after)||
                !Arrays.equals(prepare(images.player,expected,old.name()).bytes(),images.next()))
            throw new IOException("coupled player pickup differs from exact ordinary insertion");
    }
    private static int recoveredHarvestSlot(StockPlayInventoryOwner inventory,calcite.world.DeclaredStockHarvest family)throws IOException{
        int id=calcite.world.StockItemData.id(family.item()),found=-1;
        var snapshot=inventory.inventory().snapshot(inventory.selected());
        for(var row:snapshot.items())if(row.stack().item()==id){
            if(found>=0||row.slot()<0||row.slot()>8||row.stack().count()!=1||!row.stack().patch().isEmpty())
                throw new IOException("recovered cobblestone is not one exact hotbar item");
            found=row.slot();
        }
        if(found<0||snapshot.equipment().values().stream().anyMatch(stack->stack.item()==id))
            throw new IOException("recovered cobblestone hotbar item missing or ambiguous");
        return found;
    }
    /** Actual native carried-slot ingress, only the sole one-unit recovered
     * cobblestone and the current authenticated loaded motion. No generic
     * selection or persisted state is changed by this tentative receipt. */
    public static int selectRecoveredCobble(CompoundTag old,byte[] packet,calcite.game.AuthoritativeMovement.Snapshot motion)throws IOException{
        return selectRecoveredHarvest(old,packet,motion,calcite.world.DeclaredStockHarvest.STONE);
    }
    public static int selectRecoveredHarvest(CompoundTag old,byte[] packet,calcite.game.AuthoritativeMovement.Snapshot motion,
            calcite.world.DeclaredStockHarvest family)throws IOException{
        var slot=SavedPlayerPosition.number(old.children().get("SelectedItemSlot"));int selected=slot==null?0:slot.intValue();
        if(selected<0||selected>8||!motion.loaded()||motion.awaitingTeleport())throw new IOException("recovered cobble selection lacks loaded owner");
        var inventory=new StockPlayInventoryOwner(old,selected,()->true);int wanted=recoveredHarvestSlot(inventory,family);
        if(!(calcite.wire.PlayHeldInputPackets.read(packet) instanceof calcite.wire.PlayHeldInputPackets.Carried carried)||carried.slot()!=wanted)
            throw new IOException("recovered cobble selection may only select its exact hotbar slot");
        inventory.select(packet,motion,(prior,requested)->requested==wanted,null,ignored->{});
        if(inventory.selected()!=wanted)throw new IOException("recovered cobble native selection refused");
        return wanted;
    }
    private CompoundTag recoveredHarvestPlacement(CompoundTag old,int selected,int defaultMode,calcite.world.DeclaredStockHarvest family)throws IOException{
        var mode=SavedPlayerPosition.number(old.children().get("playerGameType"));
        if((mode==null?defaultMode:mode.intValue())!=0||selected<0||selected>8)
            throw new IOException("recovered cobble placement requires current Survival slot");
        var inventory=new StockPlayInventoryOwner(old,selected,()->true);
        if(recoveredHarvestSlot(inventory,family)!=selected||!inventory.consumeHeld(inventory.held()))
            throw new IOException("recovered cobblestone was not consumed exactly once");
        var changed=stockInventory.write(old,inventory.inventory(),selected);
        var fields=new java.util.LinkedHashMap<>(changed.children());
        fields.put("SelectedItemSlot",new IntTag(selected));
        return new CompoundTag(fields);
    }
    public synchronized CoupledImages prepareRecoveredCobblePlacement(CheckpointSource source,CompoundTag old,int selected,int defaultMode)throws IOException{
        return prepareRecoveredHarvestPlacement(source,old,selected,defaultMode,calcite.world.DeclaredStockHarvest.STONE);
    }
    public synchronized CoupledImages prepareRecoveredHarvestPlacement(CheckpointSource source,CompoundTag old,int selected,int defaultMode,
            calcite.world.DeclaredStockHarvest family)throws IOException{
        return prepareCoupledImages(source,recoveredHarvestPlacement(old,selected,defaultMode,Objects.requireNonNull(family)));
    }
    public synchronized void validateRecoveredCobblePlacement(CoupledImages images,int defaultMode)throws IOException{
        validateRecoveredHarvestPlacement(images,defaultMode,calcite.world.DeclaredStockHarvest.STONE);
    }
    public synchronized void validateRecoveredHarvestPlacement(CoupledImages images,int defaultMode,calcite.world.DeclaredStockHarvest family)throws IOException{
        var old=decodeNamed(images.primary());var next=decodeNamed(images.next());
        var before=(CompoundTag)old.tag();var after=(CompoundTag)next.tag();
        requireVersion(before);requireVersion(after);requireCheckpointUuid(images.player,before);requireCheckpointUuid(images.player,after);
        var slot=SavedPlayerPosition.number(after.children().get("SelectedItemSlot"));
        if(slot==null)throw new IOException("recovered cobble placement selected slot missing");
        var expected=recoveredHarvestPlacement(before,slot.intValue(),defaultMode,family);
        if(!old.name().equals(next.name())||!expected.equals(after)||
                !Arrays.equals(prepare(images.player,expected,old.name()).bytes(),images.next()))
            throw new IOException("recovered cobble placement inventory differs from exact selection/consumption");
    }
    /** Replay only the remaining exact player pair publication. The caller
     * owns the terrain journal and must retain it until all readbacks pass. */
    public synchronized void rollForwardCoupled(CoupledImages images)throws IOException{
        ensureWritable();var phase=coupledPhase(images);
        if(phase==CoupledPhase.AFTER)return;
        Path primary=file(images.player,".dat"),previous=file(images.player,".dat_old");
        var stamp=FileTime.from(java.time.Instant.ofEpochSecond(images.modifiedSeconds(),images.modifiedNanos()));
        try(var next=CheckpointStage.create(primary,images.next(),null);
                var old=phase==CoupledPhase.BEFORE?CheckpointStage.create(previous,images.primary(),stamp):null){
            if(coupledPhase(images)!=phase)throw new IOException("coupled player phase changed during preflight");
            if(old!=null)MetadataPublication.replacePair(old.temporary,previous,next.temporary,primary,p->{});
            else{next.publish();MetadataPublication.syncMoved(primary);}
        }
        if(coupledPhase(images)!=CoupledPhase.AFTER)throw new IOException("coupled player replay readback differs");
    }

    /** A pure encode from the authoritative owner's immutable snapshot. */
    public static PreparedCheckpoint prepareCheckpoint(CheckpointSource source,CompoundTag data)throws IOException{
        Objects.requireNonNull(source);
        requireCheckpointUuid(source.player,Objects.requireNonNull(data));
        return new PreparedCheckpoint(source,prepare(source.player,data,source.rootName),source.rootName);
    }

    /** The original ordinary first departure encoded an unnamed root;
     * keep that exact native body while lending the stronger current/backup
     * checkpoint CAS. This is still a detached encoder, not admission. */
    public static PreparedCheckpoint prepareDepartureCheckpoint(CheckpointSource source,CompoundTag data)throws IOException{
        Objects.requireNonNull(source);
        requireCheckpointUuid(source.player,Objects.requireNonNull(data));
        return new PreparedCheckpoint(source,prepare(source.player,data,""),"");
    }

    /**
     * Publish on the serialized storage lane while the same UUID is reserved. A caller must fence
     * the lease if any operation fails after begins; primary and backup are not one atomic write.
     */
    @FunctionalInterface public interface CheckpointBegin {void begin()throws IOException;}
    public synchronized CheckpointSource publishCheckpoint(PreparedCheckpoint ready,CheckpointBegin begins)throws IOException{
        ensureWritable();Objects.requireNonNull(ready);Objects.requireNonNull(begins);
        var before=ready.source;
        if(!folder.equals(before.folder))throw new IOException("checkpoint belongs to another player data folder");
        requireCheckpointDirectory(true);
        Path primary=file(before.player,".dat"),previous=file(before.player,".dat_old");
        var current=checkpointImage(primary);
        checkCheckpointSource(before,current,checkpointImage(previous));
        try(var next=CheckpointStage.create(primary,ready.save.compressed,null);
            var old=current==null?null:CheckpointStage.create(previous,current.bytes(),current.modified())){
            requireCheckpointDirectory(true);
            checkCheckpointSource(before,checkpointImage(primary),checkpointImage(previous));
            begins.begin();
            if(old!=null)MetadataPublication.replacePair(old.temporary,previous,next.temporary,primary,p->{});
            else{
                next.publish();
                MetadataPublication.syncMoved(primary);
            }
            return new CheckpointSource(folder,before.player,fingerprint(ready.save.compressed),before.primary,ready.rootName);
        }
    }

    /** The mixed ordinary saver may hold the exact existing primary pair
     * on its serialized lane before the one common append. No new player
     * file authority or publication method for detached NBT is provided. */
    public final class HeldCheckpoint implements AutoCloseable{
        private final PreparedCheckpoint ready;
        private final CheckpointStage next,old;
        private final CheckpointImage current,previousImage;
        private final Path primary,previous;
        private final Map<Path,Object> parents;
        private final Object primaryKey,previousKey,nextKey,oldKey;
        private boolean used,closed;
        private HeldCheckpoint(PreparedCheckpoint ready,CheckpointStage next,CheckpointStage old,
                CheckpointImage current,CheckpointImage previousImage,Path primary,Path previous,
                Map<Path,Object> parents,Object primaryKey,Object previousKey,Object nextKey,Object oldKey){
            this.ready=ready;this.next=next;this.old=old;this.current=current;this.previousImage=previousImage;
            this.primary=primary;this.previous=previous;this.parents=parents;this.primaryKey=primaryKey;this.previousKey=previousKey;
            this.nextKey=nextKey;this.oldKey=oldKey;
        }
        public void verify()throws IOException{
            synchronized(PlayerSaveFiles.this){
                if(used||closed)throw new IOException("held player checkpoint already retired");
                verifyParents(parents);verifyImage(primary,current,primaryKey);verifyImage(previous,previousImage,previousKey);
                verifyRaw(next.temporary,ready.bytes(),nextKey);
                verifyRaw(old.temporary,current.bytes(),oldKey);
            }
        }
        public CheckpointSource publish(CheckpointBegin begins)throws IOException{
            synchronized(PlayerSaveFiles.this){
                verify();used=true;begins.begin();
                verifyParents(parents);verifyImage(primary,current,primaryKey);verifyImage(previous,previousImage,previousKey);
                verifyRaw(next.temporary,ready.bytes(),nextKey);verifyRaw(old.temporary,current.bytes(),oldKey);
                MetadataPublication.replacePair(old.temporary,previous,next.temporary,primary,p->{});
                verifyParents(parents);verifyRaw(primary,ready.bytes(),nextKey);verifyRaw(previous,current.bytes(),oldKey);
                return new CheckpointSource(folder,ready.source.player,fingerprint(ready.save.compressed),ready.source.primary,ready.rootName);
            }
        }
        @Override public void close()throws IOException{
            if(closed)return;closed=true;IOException failure=null;
            try{cleanupStage(next,nextKey);}catch(IOException next){failure=next;}
            try{cleanupStage(old,oldKey);}catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(failure!=null)throw failure;
        }
    }
    private static Object regularIdentity(Path path)throws IOException{
        try{
            var a=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!a.isRegularFile()||a.fileKey()==null||!Integer.valueOf(1).equals(Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS)))
                throw new IOException("held player source lacks exclusive identity");
            return a.fileKey();
        }catch(NoSuchFileException absent){return null;}
        catch(UnsupportedOperationException|IllegalArgumentException unsupported){throw new IOException("held player identity unavailable",unsupported);}
    }
    private static void verifyParents(Map<Path,Object> parents)throws IOException{
        for(var row:parents.entrySet()){
            var a=Files.readAttributes(row.getKey(),BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!a.isDirectory()||!Objects.equals(row.getValue(),a.fileKey()))
                throw new IOException("held player parent changed");
        }
    }
    private static void verifyImage(Path path,CheckpointImage expected,Object key)throws IOException{
        var actual=checkpointImage(path);
        if(!Objects.equals(key,regularIdentity(path))||!Arrays.equals(expected==null?null:expected.bytes(),actual==null?null:actual.bytes())||
                expected!=null&&!expected.modified().equals(actual.modified()))
            throw new IOException("held player before-image changed");
    }
    private static void verifyRaw(Path path,byte[] bytes,Object key)throws IOException{
        var actual=checkpointImage(path);
        if(actual==null||key==null||!Objects.equals(key,regularIdentity(path))||!Arrays.equals(bytes,actual.bytes()))
            throw new IOException("held player exact stage/result changed");
    }
    private static void cleanupStage(CheckpointStage stage,Object key)throws IOException{
        if(stage==null)return;
        var actual=regularIdentity(stage.temporary);
        if(actual==null)return;
        if(!actual.equals(key))throw new IOException("held player cleanup identity changed");
        stage.close();
    }
    public synchronized HeldCheckpoint holdCheckpoint(PreparedCheckpoint ready)throws IOException{
        ensureWritable();Objects.requireNonNull(ready);
        if(!folder.equals(ready.source.folder))throw new IOException("foreign held player target");
        requireCheckpointDirectory(true);
        var parents=new LinkedHashMap<Path,Object>();
        for(Path at=folder;at!=null;at=at.getParent()){
            var a=Files.readAttributes(at,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!a.isDirectory()||a.fileKey()==null)throw new IOException("held player parent unavailable");
            parents.put(at,a.fileKey());
        }
        var primary=file(ready.source.player,".dat");var previous=file(ready.source.player,".dat_old");
        var current=checkpointImage(primary);var previousImage=checkpointImage(previous);
        checkCheckpointSource(ready.source,current,previousImage);
        if(current==null)throw new IOException("mixed checkpoint requires existing current player");
        var primaryKey=regularIdentity(primary);var previousKey=regularIdentity(previous);
        CheckpointStage next=null,old=null;Object nextKey=null,oldKey=null;boolean held=false;
        try{
            next=CheckpointStage.create(primary,ready.save.compressed,null);nextKey=regularIdentity(next.temporary);
            old=CheckpointStage.create(previous,current.bytes(),current.modified());oldKey=regularIdentity(old.temporary);
            var cut=new HeldCheckpoint(ready,next,old,current,previousImage,primary,previous,parents,primaryKey,previousKey,nextKey,oldKey);
            cut.verify();held=true;return cut;
        }finally{if(!held){try{cleanupStage(next,nextKey);}finally{cleanupStage(old,oldKey);}}}
    }

    private void requireCheckpointDirectory(boolean existing)throws IOException{
        for(Path at=folder;at!=null;at=at.getParent()){
            try{
                if(!Files.readAttributes(at,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                    throw new IOException("player checkpoint requires a real directory: "+at.getFileName());
            }catch(NoSuchFileException missing){
                if(existing)throw missing;
            }
        }
    }

    private static void checkCheckpointSource(CheckpointSource before,CheckpointImage current,CheckpointImage previous)
            throws IOException{
        if(!Objects.equals(before.primary,fingerprint(current))||!Objects.equals(before.previous,fingerprint(previous)))
            throw new IOException("player files changed before checkpoint publication");
    }

    private static void requireCheckpointUuid(UUID player,CompoundTag data)throws IOException{
        var tag=data.children().get("UUID");
        if(tag==null)return;
        long high=player.getMostSignificantBits(),low=player.getLeastSignificantBits();
        if(!(tag instanceof IntArrayTag uuid)||!Arrays.equals(uuid.value(),
                new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low}))
            throw new IOException("player checkpoint UUID does not match its owner");
    }

    private record CheckpointImage(byte[] bytes,FileTime modified,String digest) {}

    private static CheckpointImage checkpointImage(Path path)throws IOException{
        BasicFileAttributes before;
        try{before=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException absent){return null;}
        if(!before.isRegularFile())throw new IOException("expected a regular player file: "+path.getFileName());
        if(before.size()>COMPRESSED_LIMIT)throw new IOException("compressed player save exceeds input limit");
        byte[] bytes=storedBytes(path);
        var after=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!after.isRegularFile()||before.size()!=bytes.length||after.size()!=bytes.length
                ||!before.lastModifiedTime().equals(after.lastModifiedTime())||!Objects.equals(before.fileKey(),after.fileKey()))
            throw new IOException("player file changed while capturing checkpoint");
        return new CheckpointImage(bytes,after.lastModifiedTime(),fingerprint(bytes));
    }

    private static String fingerprint(CheckpointImage image){return image==null?null:image.digest();}
    private static String fingerprint(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private record CheckpointStage(Path target,Path temporary) implements AutoCloseable {
        static CheckpointStage create(Path target,byte[] bytes,FileTime stamp)throws IOException{
            var staged=new CheckpointStage(target,Files.createTempFile(target.getParent(),".calcite-player-",".pending"));
            try{
                putAndSync(staged.temporary,bytes);
                if(stamp!=null)Files.setLastModifiedTime(staged.temporary,stamp);
                return staged;
            }catch(IOException|RuntimeException failure){
                try{staged.close();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
        void publish()throws IOException{MetadataPublication.moveWithRetry(temporary,target);}
        public void close()throws IOException{Files.deleteIfExists(temporary);}
    }

    public synchronized void save(UUID player,CompoundTag data)throws IOException {
        ensureWritable();
        publish(prepare(player,data));
    }

    /** Refuse invalid destinations without making the directory or publishing anything. */
    public synchronized void checkSaveTargets(PreparedSave ready)throws IOException {
        regularIfPresent(file(ready.player,".dat"));
        regularIfPresent(file(ready.player,".dat_old"));
    }

    /** Publish the already encoded snapshot. The caller still owns its before-image checks. */
    public synchronized void savePrepared(PreparedSave ready)throws IOException {
        ensureWritable();
        publish(Objects.requireNonNull(ready));
    }

    private void ensureWritable()throws IOException {
        if(readOnly)throw new IOException("player saves were opened read-only");
    }

    private void publish(PreparedSave ready)throws IOException {
        UUID player=ready.player;
        Path primary=file(player,".dat"),old=file(player,".dat_old");
        checkSaveTargets(ready);
        var replacement=Files.createTempFile(folder,player+"-",".dat");
        try{
            putAndSync(replacement,ready.compressed);
            // Snapshot the existing primary first, leaving it visible until replacement completes.
            // Do not misclassify a disappearing staged/backup path during
            // an attempted move as a never-existing player primary.
            if(!Files.notExists(primary,NOFOLLOW_LINKS)){
                try(var prior=CheckpointStage.create(old,storedBytes(primary),Files.getLastModifiedTime(primary,NOFOLLOW_LINKS))){
                    MetadataPublication.replacePair(prior.temporary,old,replacement,primary,p->{});
                }
            }else{
                MetadataPublication.moveWithRetry(replacement,primary);
                MetadataPublication.syncMoved(primary);
            }
        }finally{Files.deleteIfExists(replacement);}
    }

    /** Build the current named-root player document without changing unrelated saved fields. */
    public static CompoundTag withPose(CompoundTag prior,String dimension,SavedPlayerPosition.Position p,
                                       SavedPlayerPosition.Rotation r) {
        var fields=new LinkedHashMap<String,Tag>();
        if(prior!=null)fields.putAll(prior.children());
        fields.put("DataVersion",new IntTag(VERSION));
        fields.put("Dimension",new StringTag(SavedPlayerPosition.dimensionId(dimension)));
        fields.put("Pos",new ListTag(6,List.of(
                new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z()))));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(r.yaw()),new FloatTag(r.pitch()))));
        return new CompoundTag(fields);
    }

    private static void requireVersion(CompoundTag c)throws IOException {
        var v=SavedPlayerPosition.number(c.children().get("DataVersion"));
        int version=v==null?-1:v.intValue();
        if(version!=VERSION)throw new VersionMismatch(version);
    }
    private static CompoundTag read(Path f)throws IOException {
        return decodeCurrent(storedBytes(f));
    }
    private static CompoundTag decodeCurrent(byte[] stored)throws IOException{
        var data=decode(stored);
        requireVersion(data);
        return data;
    }
    private static CompoundTag decode(byte[] stored)throws IOException {
        return (CompoundTag)decodeNamed(stored).tag();
    }
    private static Named decodeNamed(byte[] stored)throws IOException {
        var named=NbtCodec.readCompressedNamed(new ByteArrayInputStream(stored),NbtCodec.DEFAULT_LIMITS);
        if(!(named.tag() instanceof CompoundTag))
            throw new IOException("player save must be a named-root compound");
        return named;
    }
    private static byte[] storedBytes(Path f)throws IOException{
        try(var in=Files.newInputStream(f,NOFOLLOW_LINKS)){
            byte[] bytes=in.readNBytes(COMPRESSED_LIMIT+1);
            if(bytes.length>COMPRESSED_LIMIT)throw new IOException("compressed player save exceeds input limit");
            return bytes;
        }
    }
    private static byte[] gzip(CompoundTag c,String rootName)throws IOException {
        byte[] raw=NbtCodec.writeNamed(new Named(rootName,c));
        if(raw.length>RAW_LIMIT)throw new IOException("player NBT exceeds serialization limit");
        // Refuse our own writes if their NBT encoding would not load through the bounded read path.
        NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS);
        var sink=new ByteArrayOutputStream();
        try(var out=new GZIPOutputStream(sink)){out.write(raw);}
        return sink.toByteArray();
    }
    private void preserve(Path current,Path to)throws IOException {
        regularIfPresent(current);regularIfPresent(to);
        byte[] bytes=storedBytes(current);
        var stamp=Files.getLastModifiedTime(current,NOFOLLOW_LINKS);
        var tmp=Files.createTempFile(folder,"player-prev-",".dat");
        try{
            putAndSync(tmp,bytes);
            Files.setLastModifiedTime(tmp,stamp);
            Files.move(tmp,to,ATOMIC_MOVE,REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    private static void putAndSync(Path p,byte[] bytes)throws IOException {
        try(var f=FileChannel.open(p,WRITE,TRUNCATE_EXISTING,NOFOLLOW_LINKS)){
            var b=ByteBuffer.wrap(bytes);while(b.hasRemaining())f.write(b);
            f.force(true);
        }
    }
}
