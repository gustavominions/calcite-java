package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayBlockEventPacket;
import calcite.wire.ScalarItemStacks;
import calcite.wire.PlayWorldPackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.PlayParticlePackets;
import calcite.wire.PlayExplosionPackets;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PlayWorldPackets.SectionBlock;
import calcite.wire.PlayWorldPackets.SectionPosition;
import calcite.wire.PlayWorldPackets.SectionUpdate;
import calcite.world.BlockPos;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.LiveChunkEditor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Coalesces persisted block and light changes until the cohort's next publication phase. */
public final class LiveBlockPublications {
    private record ColumnKey(String dimension, ChunkPos position) {}
    record Packet(String dimension,ChunkPos column,boolean light,byte[] body,Vec3 effect,double radius,int except) {
        Packet(String dimension,ChunkPos column,boolean light,byte[] body) { this(dimension,column,light,body,null,0,-1); }
        Packet(String dimension,ChunkPos column,boolean light,byte[] body,Vec3 effect,double radius){
            this(dimension,column,light,body,effect,radius,-1);
        }
    }
    @FunctionalInterface interface Audience {
        boolean sees(String dimension,ChunkPos column,boolean light);
    }
    @FunctionalInterface interface EffectAudience {
        boolean sees(String dimension,Vec3 pos,double radius);
    }
    static List<byte[]> packetsFor(List<Packet> changes,Audience audience) {
        return packetsFor(changes,audience,(dimension,pos,radius)->audience.sees(dimension,ChunkPos.containing(pos.x(),pos.z()),false));
    }
    static List<byte[]> packetsFor(List<Packet> changes,Audience audience,EffectAudience effects) {
        return packetsFor(changes,-1,audience,effects);
    }
    static List<byte[]> packetsFor(List<Packet> changes,int viewer,Audience audience,EffectAudience effects){
        var bodies=new ArrayList<byte[]>();
        for(var change:changes){
            if(change.except()>=0&&change.except()==viewer)continue;
            if(change.effect()!=null?effects.sees(change.dimension(),change.effect(),change.radius())
                    :audience.sees(change.dimension(),change.column(),change.light()))bodies.add(change.body());
        }
        return bodies;
    }
    private final LinkedHashMap<ColumnKey,Column> columns=new LinkedHashMap<>();
    private final ArrayList<Packet> effects=new ArrayList<>();
    private Thread owner;
    private final java.util.Map<String,java.util.function.LongSupplier> levelSounds=new java.util.HashMap<>();
    // The immediate positional sound owner used by native read_entity
    // frame loads and by a certified player surface bubble flush.
    private Consumer<Packet> frameLoadSounds=packet->{};
    private boolean frameLoadSoundsBound;
    void bindFrameLoadSounds(Consumer<Packet> receiver){
        checkOwner();if(frameLoadSoundsBound)throw new IllegalStateException("frame load sound receiver already bound");
        frameLoadSounds=Objects.requireNonNull(receiver);frameLoadSoundsBound=true;
    }
    void fixedFrameLoadSound(String dimension,Vec3 at,boolean glow,long seed){
        checkOwner();
        String name="minecraft:entity."+(glow?"glow_item_frame":"item_frame")+".add_item";
        int id=ScalarItemStacks.builtin().stockSoundId(name);
        if(id<0)throw new IllegalStateException("unknown stock frame add sound "+name);
        var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.NEUTRAL,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1,1,seed);
        try{frameLoadSounds.accept(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,sound.encode(),at,16));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    @FunctionalInterface interface VibrationAudience {
        boolean send(String dimension,Vec3 at,byte[] packet);
    }
    private VibrationAudience vibrationParticles;
    void bindVibrationParticles(VibrationAudience audience){
        checkOwner();if(vibrationParticles!=null)throw new IllegalStateException("vibration audience already bound");
        vibrationParticles=Objects.requireNonNull(audience);
    }
    boolean vibration(String dimension,Vec3 at,calcite.game.BlockPos target,int ticks){
        checkOwner();
        if(vibrationParticles==null)return false;
        var update=new PlayParticlePackets.Update(new PlayParticlePackets.Particle(PlayParticlePackets.Type.VIBRATION,
                new PlayParticlePackets.BlockVibration(new BlockPos(target.x(),target.y(),target.z()),ticks)),
                false,false,at.x(),at.y(),at.z(),0,0,0,0,0,0,1,PlayParticlePackets.Randomization.DEFAULT);
        try{return vibrationParticles.send(dimension,at,update.encode());}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    /** Existing immediate centered particle audience; the native
     * bubble cut sends its four registered particles before the body
     * returns to first-good feet. No new viewer/admission API. */
    boolean stockSurfaceBubbleReady(String dimension){
        checkOwner();
        // Native send_level_events_with also flushes earlier level
        // effects. Do not overtake an existing queued effect here.
        return vibrationParticles!=null&&effects.stream().noneMatch(p->p.dimension().equals(dimension));
    }
    boolean stockSurfaceSoundReady(String dimension){
        return frameLoadSoundsBound&&stockSurfaceBubbleReady(dimension);
    }
    /** Prepare the native heard sound at its real source/seed cut.
     * The private surface turn dispatches it at the native flush, not
     * immediately on its base splash and not through the later queue. */
    Packet prepareStockSurfaceSound(String dimension,StockPlayerTravel.Step step,long seed){
        checkOwner();if(!stockSurfaceSoundReady(dimension)||step.includeSelf())
            throw new IllegalStateException("no exact immediate stock water sound owner");
        return stockPlayerSoundPacket(dimension,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seed,false);
    }
    void publishStockSurfaceSound(Packet packet){
        checkOwner();if(!stockSurfaceSoundReady(packet.dimension())||packet.except()<0)
            throw new IllegalStateException("stale native heard water sound");
        frameLoadSounds.accept(packet);
    }
    void stockSurfaceBubbleParticle(String dimension,calcite.game.BlockPos block,double ax,double az,boolean splash){
        checkOwner();if(!stockSurfaceBubbleReady(dimension))throw new IllegalStateException("no immediate quiet stock particle owner");
        var pos=new Vec3(block.x()+ax,block.y()+1.0,block.z()+az);
        var speed=splash?1F:.2F;
        var update=new PlayParticlePackets.Update(new PlayParticlePackets.Particle(
                splash?PlayParticlePackets.Type.SPLASH:PlayParticlePackets.Type.BUBBLE,PlayParticlePackets.Simple.INSTANCE),
                false,false,pos.x(),pos.y(),pos.z(),0,splash?0:.01F,0,speed,speed,speed,1,PlayParticlePackets.Randomization.DEFAULT);
        try{vibrationParticles.send(dimension,pos,update.encode());}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    /** One shared sound sequence per stock level, independently of worldgen and pitch. */
    public java.util.function.LongSupplier soundSeeds(String dimension) {
        checkOwner();
        return levelSounds.computeIfAbsent(Objects.requireNonNull(dimension),ignored->soundSeeds());
    }
    /** ServerLevel's level-sound seed advances independently of pitch and world RNG. */
    public static java.util.function.LongSupplier soundSeeds(){
        return new java.util.function.LongSupplier(){
            private long state;
            public long getAsLong(){return RegionCounters.mix(state+=RegionCounters.GOLDEN);}
        };
    }

    private static final class Column {
        ChunkPacket.Light light;
        final BitSet skySections = new BitSet(), blockSections = new BitSet();
        final TreeMap<Integer,Section> sections=new TreeMap<>();
        final LinkedHashMap<BlockPos,byte[]> skullData=new LinkedHashMap<>();
        final LinkedHashMap<BlockPos,byte[]> cookedCampfireData=new LinkedHashMap<>();
        final LinkedHashMap<BlockPos,byte[]> stockTrialData=new LinkedHashMap<>();
    }

    /** Install this sink in the dimension's LiveSimulationHooks factory. */
    public Consumer<LiveChunkEditor.Edit> sink(String dimension) {
        Objects.requireNonNull(dimension);
        return edit -> publish(dimension, edit);
    }

    private static Vec3 center(BlockPos pos){return new Vec3(pos.x()+.5,pos.y()+.5,pos.z()+.5);}

    /** The existing native cooldown BlockEvent at the held gateway, no contact path. */
    void stockGatewayCooldownEvent(String dimension,calcite.game.BlockPos pos,int block){
        shulkerEvent(dimension,pos,block,0);
    }
    void shulkerEvent(String dimension,calcite.game.BlockPos pos,int block,int count){
        checkOwner();
        var at=new BlockPos(pos.x(),pos.y(),pos.z());
        try{
            effects.add(new Packet(dimension,at.chunk(),false,PlayBlockEventPacket.fromHeard(at,1,count,block).encode(),
                    new Vec3(at.x(),at.y(),at.z()),64));
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void containerSound(String dimension,Vec3 pos,String sound,float pitch,long seed){
        checkOwner();
        var holder=new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(sound));
        var packet=new PlaySoundPackets.At(holder,PlaySoundPackets.Source.BLOCKS,
                PlaySoundPackets.Position.fromBlocks(pos.x(),pos.y(),pos.z()),.5F,pitch,seed);
        try{effects.add(new Packet(dimension,ChunkPos.containing(pos.x(),pos.z()),false,packet.encode(),pos,16));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void shulkerSound(String dimension,calcite.game.BlockPos pos,boolean open,float pitch,long seed){
        checkOwner();
        var at=new BlockPos(pos.x(),pos.y(),pos.z());
        int id=ScalarItemStacks.builtin().stockSoundId("minecraft:block.shulker_box."+(open?"open":"close"));
        var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.BLOCKS,
                PlaySoundPackets.Position.fromBlocks(at.x()+.5,at.y()+.5,at.z()+.5),.5F,pitch,seed);
        try{effects.add(new Packet(dimension,at.chunk(),false,sound.encode(),center(at),16));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void bellEvent(String dimension,calcite.game.BlockPos pos,int block,int face){
        checkOwner();var at=new BlockPos(pos.x(),pos.y(),pos.z());
        try{effects.add(new Packet(dimension,at.chunk(),false,
                PlayBlockEventPacket.fromHeard(at,1,face,block).encode(),
                new Vec3(at.x(),at.y(),at.z()),64));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void note(String dimension,calcite.game.BlockPos pos,int block,String sound,boolean direct,float pitch,long seed){
        checkOwner();
        var at=new BlockPos(pos.x(),pos.y(),pos.z());
        int id=ScalarItemStacks.builtin().stockSoundId(sound);
        if(!direct&&id<0)throw new IllegalArgumentException("unregistered note instrument "+sound);
        var packet=new PlaySoundPackets.At(direct?new PlaySoundPackets.Direct(sound,java.util.Optional.empty()):
                new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.RECORDS,
                PlaySoundPackets.Position.fromBlocks(pos.x()+.5,pos.y()+.5,pos.z()+.5),3,pitch,seed);
        try{
            effects.add(new Packet(dimension,at.chunk(),false,packet.encode(),center(at),48));
            effects.add(new Packet(dimension,at.chunk(),false,PlayBlockEventPacket.fromHeard(at,0,0,block).encode(),
                    new Vec3(at.x(),at.y(),at.z()),64));
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    /** Stock Mob.play emits a positional sound, independent of entity tracker pairing. */
    void residentIdleAmbient(String dimension,ResidentIdleAmbient.Sound heard,long seed){
        checkOwner();
        var at=heard.at();var kind=heard.kind();
        int id=ScalarItemStacks.builtin().stockSoundId(kind.name());
        if(id<0)throw new IllegalStateException("unknown stock ambient sound "+kind.name());
        var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),kind.source(),
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),kind.volume(),heard.pitch(),seed);
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,sound.encode(),at,16));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    void ordinaryArrowSound(String dimension,Vec3 at,float pitch,long seed){
        checkOwner();
        int id=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.arrow.hit");
        if(id<0)throw new IllegalStateException("unknown stock arrow sound");
        var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.NEUTRAL,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1F,pitch,seed);
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,sound.encode(),at,16));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    void itemHoneySound(String dimension,Vec3 at,long seed){
        honeySound(dimension,at,seed,PlaySoundPackets.Source.AMBIENT);
    }
    void rocketHoneySound(String dimension,Vec3 at,long seed){
        honeySound(dimension,at,seed,PlaySoundPackets.Source.NEUTRAL);
    }
    private void honeySound(String dimension,Vec3 at,long seed,PlaySoundPackets.Source source){
        checkOwner();
        var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(
                ScalarItemStacks.builtin().stockSoundId("minecraft:block.honey_block.slide")),
                source,PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1,1,seed);
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,sound.encode(),at,16));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    /** Queue a level event for players close enough to receive it. */
    public void levelEvent(String dimension,calcite.game.BlockPos pos,int id,int data) {
        checkOwner();
        var at=new BlockPos(pos.x(),pos.y(),pos.z());
        effects.add(new Packet(dimension,at.chunk(),false,PlayDiggingBinding.levelEvent(id,pos,data,false),center(at),64));
    }
    /** Native Heard.Event uses integer position for range tests, unlike ordinary block sound. */
    public void levelEventFrom(String dimension,calcite.game.BlockPos pos,int id,int data,int except){
        checkOwner();
        var at=new BlockPos(pos.x(),pos.y(),pos.z());
        effects.add(new Packet(dimension,at.chunk(),false,PlayDiggingBinding.levelEvent(id,pos,data,false),
                new Vec3(pos.x(),pos.y(),pos.z()),64,except));
    }
    /** Queue a positional block sound with vanilla's volume-dependent hearing range. */
    public void sound(String dimension,calcite.game.BlockPos pos,String id,float volume,float pitch,long seed) {
        checkOwner();
        String key=id.indexOf(':')<0?"minecraft:"+id:id;
        blockSound(dimension,pos,new PlaySoundPackets.Direct(key,java.util.Optional.empty()),volume,pitch,seed,-1);
    }
    public void stockBlockSound(String dimension,calcite.game.BlockPos pos,String key,float volume,float pitch,long seed){
        stockBlockSound(dimension,pos,key,volume,pitch,seed,-1);
    }
    public void stockBlockSound(String dimension,calcite.game.BlockPos pos,String key,float volume,float pitch,long seed,int except){
        checkOwner();
        int id=ScalarItemStacks.builtin().stockSoundId(key);
        if(id<0)throw new IllegalArgumentException("unknown stock sound "+key);
        blockSound(dimension,pos,new PlaySoundPackets.Registered(id),volume,pitch,seed,except);
    }
    /** Native hive_buzzes uses the bottom-center, not ordinary block center. */
    void stockHiveBuzz(String dimension,calcite.game.BlockPos pos){
        checkOwner();var at=new Vec3(pos.x()+.5,pos.y(),pos.z()+.5);
        int id=ScalarItemStacks.builtin().stockSoundId("minecraft:block.beehive.work");
        var packet=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.BLOCKS,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1F,1F,soundSeeds(dimension).getAsLong());
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,packet.encode(),at,16));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    /** Native positional registered sound in PLAYERS, rather than BLOCKS. */
    public void stockPlayerCategorySound(String dimension,calcite.game.BlockPos pos,String key,float volume,float pitch,long seed){
        checkOwner();int id=ScalarItemStacks.builtin().stockSoundId(key);
        if(id<0)throw new IllegalArgumentException("unknown stock sound "+key);
        positionalSound(dimension,pos,new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.PLAYERS,volume,pitch,seed,-1);
    }
    /** Native player consumable positional sounds in the existing level
     * publication owner. Self exclusion and fixed holder range are preserved. */
    void stockConsumeSound(String dimension,Vec3 position,LiveStockItemUseWorld.SoundRequest request){
        checkOwner();
        var sound=request.sound();
        PlaySoundPackets.Holder holder=sound.direct()?
                new PlaySoundPackets.Direct(sound.name(),java.util.Optional.ofNullable(sound.range())):
                new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(sound.name()));
        Vec3 at=request.blockCenter()?new Vec3(Math.floor(position.x())+.5,Math.floor(position.y())+.5,Math.floor(position.z())+.5):position;
        double radius=sound.direct()&&sound.range()!=null?sound.range():16*Math.max(1,request.volume());
        var packet=new PlaySoundPackets.At(holder,PlaySoundPackets.Source.PLAYERS,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),request.volume(),request.pitch(),soundSeeds(dimension).getAsLong());
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,packet.encode(),at,radius,request.except()));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    /** Player.playStepSound on the witnessed ordinary unit-cube floor.
     * Native play_sound_except consumes a level seed even with no audience. */
    void stockPlayerStoneStep(String dimension,Vec3 at,int entity,long seed){
        stockPlayerGroundStep(dimension,at,entity,"minecraft:block.stone.step",seed);
    }
    void stockPlayerGroundStep(String dimension,Vec3 at,int entity,String stockSound,long seed){
        stockPlayerTravelSound(dimension,at,entity,stockSound,.15F,1F,seed);
    }
    /** Registered native player-owned positional sound: STEP, splash
     * or swim. Level seed remains independent of the player's random. */
    void stockPlayerTravelSound(String dimension,Vec3 at,int entity,String stockSound,float volume,float pitch,long seed){
        stockPlayerTravelSound(dimension,at,entity,stockSound,volume,pitch,seed,false);
    }
    void stockPlayerTravelSound(String dimension,Vec3 at,int entity,String stockSound,float volume,float pitch,long seed,boolean includeSelf){
        checkOwner();effects.add(stockPlayerSoundPacket(dimension,at,entity,stockSound,volume,pitch,seed,includeSelf));
    }
    private Packet stockPlayerSoundPacket(String dimension,Vec3 at,int entity,String stockSound,float volume,float pitch,long seed,boolean includeSelf){
        int id=ScalarItemStacks.builtin().stockSoundId(stockSound);
        if(id<0)throw new IllegalArgumentException("unknown witnessed player travel sound");
        var sound=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.PLAYERS,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),volume,pitch,seed);
        try{return new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,sound.encode(),at,16*Math.max(1F,volume),includeSelf?-1:entity);}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    /** Native held BucketItem's playSound(except, ...): pickup at the player,
     * ordinary empty/hiss at the selected block center. */
    void stockBucketSound(String dimension,Vec3 at,String key,PlaySoundPackets.Source source,float volume,float pitch,int except){
        checkOwner();
        var holder=new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(key));
        var packet=new PlaySoundPackets.At(holder,source,PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),
                volume,pitch,soundSeeds(dimension).getAsLong());
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,packet.encode(),at,16*Math.max(1F,volume),except));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    /** Native instrument sound is an entity sound in the records category.
     * Its stock range is the volume-scaled radius, excluding its player. */
    void stockHornSound(String dimension,Vec3 at,int entity,calcite.game.PlayerItemUse.Timed use){
        checkOwner();
        if(use.kind()!=calcite.game.PlayerItemUse.TimedKind.HORN)throw new IllegalArgumentException("not a stock horn");
        var holder=new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(use.sound()));
        var packet=new PlaySoundPackets.FromEntity(holder,PlaySoundPackets.Source.RECORDS,entity,use.volume(),1F,soundSeeds(dimension).getAsLong());
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,packet.encode(),at,16*Math.max(1F,use.volume()),entity));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    private void blockSound(String dimension,calcite.game.BlockPos pos,PlaySoundPackets.Holder holder,float volume,float pitch,long seed,int except){
        positionalSound(dimension,pos,holder,PlaySoundPackets.Source.BLOCKS,volume,pitch,seed,except);
    }
    private void positionalSound(String dimension,calcite.game.BlockPos pos,PlaySoundPackets.Holder holder,PlaySoundPackets.Source source,float volume,float pitch,long seed,int except){
        var at=new BlockPos(pos.x(),pos.y(),pos.z());
        var packet=new PlaySoundPackets.At(holder,
                source,PlaySoundPackets.Position.fromBlocks(pos.x()+.5,pos.y()+.5,pos.z()+.5),
                volume,pitch,seed);
        try {
            effects.add(new Packet(dimension,at.chunk(),false,packet.encode(),center(at),16*Math.max(1,volume),except));
        } catch(IOException failure) { throw new java.io.UncheckedIOException(failure); }
    }
    /** Queue the visual result only; the world has already decided block changes and recipients use a 64-block radius. */
    public void explosion(String dimension,PlayExplosionPackets.Blast blast)throws IOException {
        checkOwner();
        var c=blast.center();
        effects.add(new Packet(dimension,ChunkPos.containing(c.x(),c.z()),false,blast.encode(),new Vec3(c.x(),c.y(),c.z()),64));
    }

    /** Native jukebox's purely visual count-zero note, not audio playback. */
    void jukeboxNote(String dimension,calcite.game.BlockPos pos,float color){
        checkOwner();
        var at=new Vec3(pos.x()+.5,pos.y()+(double)1.2f,pos.z()+.5);
        var update=new PlayParticlePackets.Update(new PlayParticlePackets.Particle(PlayParticlePackets.Type.NOTE,PlayParticlePackets.Simple.INSTANCE),
                false,false,at.x(),at.y(),at.z(),color,0,0,1,1,1,0,PlayParticlePackets.Randomization.DEFAULT);
        try{effects.add(new Packet(dimension,ChunkPos.containing(at.x(),at.z()),false,update.encode(),at,32));}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    /** Queue a level particle packet for nearby players. */
    public void particles(String dimension,PlayParticlePackets.Update update) {
        checkOwner();
        var at=new BlockPos((int)Math.floor(update.x()),(int)Math.floor(update.y()),(int)Math.floor(update.z()));
        try {
            effects.add(new Packet(dimension,at.chunk(),false,update.encode(),center(at),update.overrideLimiter()?512:32));
        } catch(IOException failure) { throw new java.io.UncheckedIOException(failure); }
    }
    /** Coalesce a block notification with the ordinary edited-block publications. */
    public void blockChanged(String dimension,calcite.game.BlockPos pos,int state) {
        checkOwner();
        var at=new BlockPos(pos.x(),pos.y(),pos.z());
        columns.computeIfAbsent(new ColumnKey(dimension,at.chunk()),ignored->new Column())
                .sections.computeIfAbsent(at.y()>>4,ignored->new Section()).put(SectionBlock.index(at),state);
    }

    /** The real cooked campfire's sendBlockUpdated, paired with its Items-only update tag. */
    void cookedCampfire(String dimension,calcite.game.BlockPos pos,int state,calcite.wire.PlayBlockEntityDataPacket data){
        checkOwner();var at=new BlockPos(pos.x(),pos.y(),pos.z());
        if(!LiveStockStations.litStockCampfire(state)||!at.equals(data.position())||
                data.type()!=calcite.world.VanillaWorldRegistries.v26_4_1().blockEntityType("minecraft:campfire")||
                !data.updateTag().children().keySet().equals(java.util.Set.of("Items")))throw new IllegalArgumentException("not a cooked stock campfire receipt");
        blockChanged(dimension,pos,state);
        try{columns.get(new ColumnKey(dimension,at.chunk())).cookedCampfireData.put(at,data.encode());}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    /** The held trial spawner state changed; its native update tag follows
     * the block change even when its non-active tag is empty. */
    void stockTrialSpawner(String dimension,calcite.game.BlockPos pos,int state,calcite.wire.NbtCodec.CompoundTag row){
        checkOwner();var at=new BlockPos(pos.x(),pos.y(),pos.z());
        if(!LiveStockTrialSpawners.trialState(state)||!LiveStockTrialSpawners.isTrial(row))
            throw new IllegalArgumentException("not a held stock trial state update");
        var entity=calcite.world.FreshStockLighting.project(at.chunk(),row,LiveStockTrialSpawners.active(state)).orElseThrow();
        var tag=entity.data() instanceof calcite.wire.NbtCodec.CompoundTag t?t:new calcite.wire.NbtCodec.CompoundTag(java.util.Map.of());
        blockChanged(dimension,pos,state);
        try{columns.get(new ColumnKey(dimension,at.chunk())).stockTrialData.put(at,
                new calcite.wire.PlayBlockEntityDataPacket(at,entity.kind(),tag).encode());}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    private void publish(String dimension, LiveChunkEditor.Edit edit) {
        checkOwner();
        var block=edit.block();
        if(block!=null) {
            var pos=BlockPos.unpack(block.packedPosition());
            var column=columns.computeIfAbsent(new ColumnKey(dimension,pos.chunk()),ignored->new Column());
            column.sections.computeIfAbsent(pos.y()>>4,ignored->new Section()).put(SectionBlock.index(pos),block.stateId());
            column.skullData.remove(pos);
            column.stockTrialData.remove(pos);
            // A later replacement supersedes the queued completion. If it
            // keeps the campfire, project the final held row for this position.
            if(column.cookedCampfireData.remove(pos)!=null){
                var r=calcite.world.VanillaWorldRegistries.v26_4_1();
                String kind=r.blockName(r.blockType(block.stateId()));
                if(kind.equals("minecraft:campfire")||kind.equals("minecraft:soul_campfire"))for(var change:edit.changes()){
                    if(!change.position().equals(pos.chunk()))continue;
                    for(var entity:change.packet().blockEntities())if(entity.x()==(pos.x()&15)&&entity.y()==pos.y()&&entity.z()==(pos.z()&15)&&
                            entity.kind()==r.blockEntityType("minecraft:campfire")&&entity.data() instanceof calcite.wire.NbtCodec.CompoundTag tag){
                        try{column.cookedCampfireData.put(pos,new calcite.wire.PlayBlockEntityDataPacket(pos,entity.kind(),tag).encode());}
                        catch(IOException e){throw new java.io.UncheckedIOException(e);}
                    }
                }
            }
            if(calcite.world.LiveChunkEditor.skull(block.stateId()))for(var change:edit.changes()){
                if(!change.position().equals(pos.chunk()))continue;
                for(var entity:change.packet().blockEntities())if(entity.x()==(pos.x()&15)&&entity.y()==pos.y()&&entity.z()==(pos.z()&15)
                        &&entity.data() instanceof calcite.wire.NbtCodec.CompoundTag data){
                    try{column.skullData.put(pos,new calcite.wire.PlayBlockEntityDataPacket(pos,entity.kind(),data).encode());}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                }
            }
        }
        for(var change:edit.changes()) {
            var column=columns.get(new ColumnKey(dimension,change.position()));
            if(column!=null&&column.light!=null) column.light=change.packet().light();
        }
        for(var change:edit.lights()) {
            var column=columns.computeIfAbsent(new ColumnKey(dimension,change.position()),ignored->new Column());
            column.light=change.snapshot();
            change.sky().forEach(column.skySections::set);
            change.block().forEach(column.blockSections::set);
        }
    }

    List<Packet> drain() throws IOException {
        checkOwner();
        var result=new ArrayList<Packet>(columns.size());
        for(var entry:columns.entrySet()){
            var key=entry.getKey();
            var column=entry.getValue();
            if(column.light!=null)
                result.add(new Packet(key.dimension(),key.position(),true,new ChunkPacket.LightUpdate(key.position(),
                        column.light.sections(column.skySections,column.blockSections)).encode()));
            for(var section:column.sections.entrySet()){
                var pos=new SectionPosition(key.position().x(),section.getKey(),key.position().z());
                var changes=section.getValue().blocks();
                byte[] wire;
                if(changes.size()==1){
                    var block=changes.getFirst();
                    wire=PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Update(
                            pos.block(block.index()).pack(),block.stateId()));
                }else wire=PlayWorldPackets.writeSectionBlocks(new SectionUpdate(pos,changes));
                result.add(new Packet(key.dimension(),key.position(),false,wire));
                for(var block:changes){
                    byte[] data=column.cookedCampfireData.get(pos.block(block.index()));
                    if(data==null)data=column.stockTrialData.get(pos.block(block.index()));
                    if(data!=null)result.add(new Packet(key.dimension(),key.position(),false,data));
                }
            }
            for(byte[] data:column.skullData.values())result.add(new Packet(key.dimension(),key.position(),false,data));
        }
        result.addAll(effects);
        columns.clear(); effects.clear();
        return List.copyOf(result);
    }

    /** The original's section position set visits zero first, then buckets from last to first. */
    private static final class Section {
        private short[] index=new short[32];
        private int[] state=new int[32];
        private int count,zeroState;
        private boolean zero;

        void put(int key,int value){
            if(key==0){
                zeroState=value;
                if(zero)return;
                zero=true;
            }else{
                int slot=slot(key,index);
                state[slot]=value;
                if(index[slot]!=0)return;
                index[slot]=(short)key;
            }
            if(count++>=index.length*3/4)grow();
        }

        List<SectionBlock> blocks(){
            var out=new ArrayList<SectionBlock>(count);
            if(zero)out.add(new SectionBlock(0,zeroState));
            for(int i=index.length-1;i>=0;i--)
                if(index[i]!=0)out.add(new SectionBlock(index[i],state[i]));
            return out;
        }

        private void grow(){
            var keys=new short[index.length<<1];
            var values=new int[keys.length];
            for(int i=index.length-1;i>=0;i--){
                if(index[i]==0)continue;
                int slot=slot(index[i],keys);
                keys[slot]=index[i];
                values[slot]=state[i];
            }
            index=keys;
            state=values;
        }

        private static int slot(int key,short[] keys){
            int hash=key*0x9e3779b9;
            int mask=keys.length-1;
            int at=(hash^(hash>>>16))&mask;
            while(keys[at]!=0&&keys[at]!=key)at=(at+1)&mask;
            return at;
        }
    }

    private void checkOwner() {
        if (owner == null) owner = Thread.currentThread();
        if (owner != Thread.currentThread()) throw new IllegalStateException("block publications belong to the world owner");
    }
}
