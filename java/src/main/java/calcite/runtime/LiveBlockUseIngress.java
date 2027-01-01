package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement.Angles;
import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.game.BlockPos;
import calcite.game.Mining;
import calcite.game.PlayBlockUseBinding;
import calcite.game.PlayDiggingBinding;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayerBlockUse.BlockResult;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Owner-scoped use-on-block input for ordinary full cubes and levers. */
public final class LiveBlockUseIngress {
    private final Thread owner = Thread.currentThread();
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final StockPlayInventoryOwner inventory;
    private final LiveItemEntities items;
    private final Supplier<Snapshot> motion;
    private final BooleanSupplier sneaking;
    private final Predicate<BlockPos> border, protectedAt;
    private final Predicate<Aabb> noEntityCollision;
    private final Consumer<Hand> swing;
    private final int minY, maxY;
    private final LiveBucketUse buckets;
    private final calcite.game.MovementShapeCatalog shapes;
    private final java.util.UUID playerId;
    private int playerEntity=-1;
    void withPlayerEntity(int entity){check();if(entity<0)throw new IllegalArgumentException("player entity");playerEntity=entity;}
    private final Map<Integer,Integer> cubes;
    private final int craftingTable,observerItem;
    private final PlayBlockUseBinding<Stack,Void> binding;
    private LiveStockStations stations;
    private java.util.random.RandomGenerator stockSnowballLevelRandom;
    private java.util.function.LongSupplier stockSnowballSoundSeed;
    private Supplier<java.util.Set<java.util.UUID>> stockSnowballOwners;
    private Consumer<byte[]> stockSnowballOtherSound;
    private java.util.function.BiConsumer<LiveSnowballs.View,Consumer<byte[]>> stockSnowballPair;
    private Consumer<Hand> stockSnowballSwing;
    void withStockSnowballLaunch(java.util.random.RandomGenerator levelRandom,java.util.function.LongSupplier soundSeed,
            Supplier<java.util.Set<java.util.UUID>> owners,Consumer<byte[]> otherSound,java.util.function.BiConsumer<LiveSnowballs.View,Consumer<byte[]>> pair,Consumer<Hand> swing){
        check();if(stockSnowballLevelRandom!=null)throw new IllegalStateException("snowball launch already bound");
        stockSnowballLevelRandom=Objects.requireNonNull(levelRandom);stockSnowballSoundSeed=Objects.requireNonNull(soundSeed);
        stockSnowballOwners=Objects.requireNonNull(owners);stockSnowballOtherSound=Objects.requireNonNull(otherSound);
        stockSnowballPair=Objects.requireNonNull(pair);stockSnowballSwing=Objects.requireNonNull(swing);
    }
    private boolean exactSnowball(Hand hand,Snapshot current,Stack held,int slot,Consumer<byte[]> send,String chargedGroup)throws IOException{
        if(stockSnowballLevelRandom==null||playerEntity<0)return false;
        var p=current.position();
        var nativeShot=items.launchStockSnowball(playerId,held,current,stockSnowballLevelRandom,stockSnowballOwners.get(),pitch->{
            try{
                int id=calcite.wire.ScalarItemStacks.builtin().stockSoundId("minecraft:entity.snowball.throw");
                byte[] packet=new calcite.wire.PlaySoundPackets.At(new calcite.wire.PlaySoundPackets.Registered(id),
                        calcite.wire.PlaySoundPackets.Source.NEUTRAL,calcite.wire.PlaySoundPackets.Position.fromBlocks(p.x(),p.y(),p.z()),
                        .5F,pitch,stockSnowballSoundSeed.getAsLong()).encode();
                send.accept(packet);stockSnowballOtherSound.accept(packet);
            }catch(ProtocolException failure){throw new UncheckedIOException(failure);}
        });
        if(nativeShot.isEmpty())return false;
        // The actual cohort gets the birth before ITEM_USED/hand consumption.
        stockSnowballPair.accept(nativeShot.orElseThrow(),send);
        inventory.countUsed(held.item());
        if(current.profile().mode()!=calcite.game.AuthoritativeMovement.Mode.CREATIVE){
            var carried=inventory.inventory();
            if(!Objects.equals(carried.menuSlot(slot),held))throw new IllegalStateException("stock snowball changed during launch");
            carried.setMenuSlot(slot,held.count()==1?null:new Stack(held.item(),held.count()-1,held.patch()));
            inventory.ingress().repair(send);
        }
        inventory.startUseCooldown(held,send,chargedGroup);
        stockSnowballSwing.accept(hand);
        return true;
    }
    private Supplier<java.util.Set<java.util.UUID>> stockRocketOwners;
    private java.util.function.BiConsumer<LiveFireworks.View,Consumer<byte[]>> stockRocketPair;
    private Consumer<Hand> stockRocketSwing;
    void withStockGroundRocket(Supplier<java.util.Set<java.util.UUID>> owners,
            java.util.function.BiConsumer<LiveFireworks.View,Consumer<byte[]>> pair,Consumer<Hand> swing){
        check();if(stockRocketOwners!=null)throw new IllegalStateException("stock ground rocket already bound");
        stockRocketOwners=Objects.requireNonNull(owners);stockRocketPair=Objects.requireNonNull(pair);stockRocketSwing=Objects.requireNonNull(swing);
    }
    private boolean exactGroundRocket(Stack held,calcite.game.Vec3 at,Snapshot current)throws IOException{
        if(stockRocketOwners==null||playerEntity<0)return false;
        var shot=items.launchStockGroundRocket(playerId,held,at,current,stockRocketOwners.get());
        if(shot.isEmpty())return false;
        stockRocketPair.accept(shot.orElseThrow(),output);
        // Native rocket_on consumes one only after immediate pairing,
        // then awards ITEM_USED. The entity still carries the whole stack.
        if(current.profile().mode()!=calcite.game.AuthoritativeMovement.Mode.CREATIVE){
            if(!inventory.consumeHeld(held))throw new IllegalStateException("stock rocket held owner changed");
            inventory.ingress().repair(output);
        }
        inventory.countUsed(held.item());stockRocketSwing.accept(Hand.MAIN);return true;
    }
    private java.util.function.BiConsumer<Hand,Consumer<byte[]>> stockMealSwing;
    private Consumer<calcite.game.Vec3> stockMealFinish;
    void withStockBoneMeal(Consumer<calcite.game.Vec3> finish,
            java.util.function.BiConsumer<Hand,Consumer<byte[]>> swing){
        check();if(stockMealSwing!=null)throw new IllegalStateException("bone meal already bound");
        stockMealFinish=Objects.requireNonNull(finish);stockMealSwing=Objects.requireNonNull(swing);
    }
    private boolean directBoneMeal(PlayerBlockUse.Interaction<Stack> click,PlayerBlockUse.Effects<Stack> effects){
        var held=click.held();var hit=click.hit();var mode=click.player().mode();var current=motion.get();
        boolean creative=mode==calcite.game.AuthoritativeMovement.Mode.CREATIVE;
        int slot=hit.hand()==Hand.MAIN?36+inventory.selected():45;
        if(stockMealSwing==null||playerEntity<0||!current.profile().body().alive()||
                mode!=calcite.game.AuthoritativeMovement.Mode.SURVIVAL&&!creative||creative!=inventory.creativeItemUseAllowed()||
                !StockBoneMeal.candidate(held)||!Objects.equals(inventory.inventory().menuSlot(slot),held))return false;
        try{
            if(!blocks.growStockPlant(hit.pos(),click.state(),minY,maxY,p->border.test(p)&&!protectedAt.test(p)&&visible(p)))return false;
        }catch(IOException e){throw new UncheckedIOException(e);}
        if(held.count()>1)stockMealFinish.accept(current.position());
        if(!Objects.equals(inventory.inventory().menuSlot(slot),held))throw new IllegalStateException("bone meal changed during growth");
        if(!creative)inventory.inventory().setMenuSlot(slot,held.count()==1?null:new Stack(held.item(),held.count()-1,held.patch()));
        inventory.countUsed(held.item());
        // send_level_events_with sends the requester inline; the cohort gets the same event once.
        blocks.stockMealEvent(hit.pos(),playerEntity);output.accept(PlayDiggingBinding.levelEvent(1505,hit.pos(),15,false));
        stockMealSwing.accept(hit.hand(),output);effects.quiet();return true;
    }
    private Consumer<Hand> stockBucketSwing;
    void withStockBucket(java.util.random.RandomGenerator random,LiveBlockPublications publications,String dimension,
                         LiveBucketUse.FluidReceipt receipt,Consumer<Hand> swing){
        check();if(stockBucketSwing!=null)throw new IllegalStateException("stock bucket already bound");
        buckets.bindNative(random,publications,dimension,playerEntity,receipt);
        stockBucketSwing=Objects.requireNonNull(swing);
    }
    private StockMapScaling emptyMapOwner;
    private String emptyMapDimension;
    private java.util.function.LongSupplier emptyMapSoundSeed;
    private Consumer<byte[]> emptyMapOtherSound;
    private Consumer<Hand> emptyMapSwing;
    void withEmptyMapUse(StockMapScaling owner,String dimension,java.util.function.LongSupplier levelSoundSeed,
                         Consumer<byte[]> otherSound,Consumer<Hand> swing){
        check();
        if(emptyMapOwner!=null)throw new IllegalStateException("empty map owner already bound");
        emptyMapOwner=Objects.requireNonNull(owner);emptyMapDimension=Objects.requireNonNull(dimension);
        emptyMapSoundSeed=Objects.requireNonNull(levelSoundSeed);emptyMapOtherSound=Objects.requireNonNull(otherSound);
        emptyMapSwing=Objects.requireNonNull(swing);
    }
    /** Ordinary server-only use; a full noncreative overflow needs a
     * separate exact physical-drop owner. Never allocate before that refusal. */
    private boolean emptyMapInAir(Hand hand,Snapshot current,Stack held,int slot,Consumer<byte[]> send){
        if(emptyMapOwner==null||playerEntity<0||inventory.tableOpen()||held.count()<1||held.count()>64||!held.patch().isEmpty())return false;
        boolean creative=current.profile().mode()==calcite.game.AuthoritativeMovement.Mode.CREATIVE;
        if(creative!=inventory.creativeItemUseAllowed())return false;
        boolean swap=!creative&&held.count()==1;
        if(!creative&&!swap){
            // A fresh filled map's ID is only known after durable allocation.
            // Native first-empty is an unconditional fitting destination;
            // a full inventory's unknown future-ID merge or drop isn't proved.
            boolean room=false;
            for(int n=0;n<calcite.game.PlayerInventory.SLOTS;n++)if(inventory.inventory().slot(n,inventory.selected())==null){room=true;break;}
            if(!room)return false;
        }
        var at=current.position();
        var map=emptyMapOwner.freshStockMap(emptyMapDimension,at.x(),at.z());
        if(map==null)return false;
        // Use the actual normal Inventory.add plan, including selected,
        // offhand and physical matching stacks before the first empty slot.
        var give=swap?null:inventory.prepareGive(map,1);
        if(!creative&&give!=null&&!give.overflow().isEmpty())
            throw new IllegalStateException("preflight empty map insertion lost room");
        // The map family reached its durable owner before exposing the new ID.
        // The ordinary sound and stat are native before the hand replacement.
        inventory.countUsed(held.item());
        try{
            int id=calcite.wire.ScalarItemStacks.builtin().stockSoundId("minecraft:ui.cartography_table.take_result");
            byte[] sound=new calcite.wire.PlaySoundPackets.FromEntity(new calcite.wire.PlaySoundPackets.Registered(id),
                    calcite.wire.PlaySoundPackets.Source.PLAYERS,playerEntity,1F,1F,emptyMapSoundSeed.getAsLong()).encode();
            send.accept(sound);emptyMapOtherSound.accept(sound);
        }catch(ProtocolException failure){throw new UncheckedIOException(failure);}
        if(!Objects.equals(inventory.inventory().menuSlot(slot),held))
            throw new IllegalStateException("empty map hand changed during allocation");
        if(swap)inventory.inventory().setMenuSlot(slot,map);
        else if(creative){
            // Native Inventory.add with infinite materials discards what
            // cannot be inserted; a real allocated map ID still exists.
            give.commit();
        }else give.consumeOneAndCommit(slot,held);
        // Native sends full inventory only when noncreative consumed a map.
        // Creative insertion is published by the ordinary menu's delta pass;
        // a discarded creative result produces no phantom inventory delta.
        if(!creative)inventory.ingress().repair(send);
        emptyMapSwing.accept(hand);
        return true;
    }
    private StockMapScaling bannerMapOwner;
    private String bannerMapDimension;
    private Supplier<java.util.OptionalLong> bannerMapTime;
    void withMapBannerUse(StockMapScaling owner,String dimension,Supplier<java.util.OptionalLong> time){
        check();if(bannerMapOwner!=null)throw new IllegalStateException("map banner owner already bound");
        bannerMapOwner=Objects.requireNonNull(owner);bannerMapDimension=Objects.requireNonNull(dimension);
        bannerMapTime=Objects.requireNonNull(time);
    }
    private boolean mapOnBanner(PlayerBlockUse.Interaction<Stack> click){
        // Preserve the existing ingress gates, including the main-hand
        // selection, visible block, reach, border, protection, loading,
        // plugin/cooldown and spectator dispatch. No other hand route.
        if(bannerMapOwner==null||click.hit().hand()!=Hand.MAIN||!Objects.equals(click.held(),inventory.held())||
                click.player().mode()==calcite.game.AuthoritativeMovement.Mode.ADVENTURE||
                inventory.tableOpen())return false;
        var banner=world.stockMapBannerAt(click.hit().pos(),click.state());if(banner==null)return false;
        try{
            if(!bannerMapOwner.toggleBanner(inventory,click.held(),bannerMapDimension,banner,bannerMapTime.get()))return false;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        inventory.countUsed(click.held().item());return true;
    }

    private PreparedWorldPlay.BlockPlacementHandler placement;
    private Predicate<PlayerBlockUse.Interaction<Stack>> bedUse;
    private Predicate<PlayerBlockUse.Interaction<Stack>> anchorUse;
    private boolean stripOffhand;
    private boolean cauldronHands;
    private Consumer<byte[]> output;
    private java.util.function.BiConsumer<BlockPos,String> placedState=(at,state)->{};
    @FunctionalInterface interface PlacementObserver {
        void placed(BlockPos pos,BlockPos against,int live,Hand hand,String item);
    }
    private BooleanSupplier listensForPlacement;
    private PlacementObserver placementObserver;
    void withCommittedPlacement(BooleanSupplier listens,PlacementObserver observer){
        check();
        if(placementObserver!=null)throw new IllegalStateException("placement observer already bound");
        listensForPlacement=Objects.requireNonNull(listens);placementObserver=Objects.requireNonNull(observer);
    }
    void onPlaced(Consumer<String> listener){Objects.requireNonNull(listener);onPlaced((at,state)->listener.accept(state));}
    void onPlaced(java.util.function.BiConsumer<BlockPos,String> listener){placedState=Objects.requireNonNull(listener);}
    private Predicate<calcite.world.ChunkPos> sent;
    private int pending = -1;

    public LiveBlockUseIngress(LivePlayWorld world, LiveBlockUpdates blocks, StockPlayInventoryOwner inventory,
            Supplier<Snapshot> motion, BooleanSupplier sneaking, int minY, int maxY,
            Predicate<BlockPos> border, Predicate<BlockPos> protectedAt, Predicate<Aabb> noEntityCollision,
            Consumer<Hand> swing, LiveItemEntities items,boolean ultrawarm,calcite.game.MovementShapeCatalog shapes,
            java.util.UUID playerId) {
        this.world = Objects.requireNonNull(world); this.blocks = Objects.requireNonNull(blocks);
        this.inventory = Objects.requireNonNull(inventory); this.motion = Objects.requireNonNull(motion);
        this.items = items;
        this.sneaking = Objects.requireNonNull(sneaking); this.border = Objects.requireNonNull(border);
        this.protectedAt = Objects.requireNonNull(protectedAt); this.noEntityCollision = Objects.requireNonNull(noEntityCollision);
        this.swing = Objects.requireNonNull(swing);
        if (minY >= maxY) throw new IllegalArgumentException("invalid dimension bounds");
        this.minY = minY; this.maxY = maxY;
        buckets=new LiveBucketUse(world,blocks,inventory,ultrawarm);
        this.shapes=Objects.requireNonNull(shapes);
        this.playerId=Objects.requireNonNull(playerId);
        var states = VanillaWorldRegistries.v26_4_1().blockStates();
        craftingTable = states.decode(new StringTag("minecraft:crafting_table"));
        observerItem = StockItemData.id("minecraft:observer");
        var allowed = new HashMap<Integer,Integer>();
        for (String name : List.of("stone", "cobblestone", "dirt", "coarse_dirt", "granite", "diorite", "andesite",
                "deepslate", "bricks", "stone_bricks", "glass", "glowstone", "respawn_anchor", "sandstone", "red_sandstone",
                "oak_planks", "spruce_planks", "birch_planks", "jungle_planks", "acacia_planks",
                "dark_oak_planks", "mangrove_planks", "cherry_planks", "pale_oak_planks",
                "crimson_planks", "warped_planks", "bamboo_planks", "crafting_table", "redstone_block", "redstone_lamp","note_block")) {
            String key = "minecraft:" + name;
            allowed.put(StockItemData.id(key), states.decode(new StringTag(key)));
        }
        cubes = Map.copyOf(allowed);
        binding = new PlayBlockUseBinding<>(new PlayerBlockUse<>(new World()));
    }
    public static boolean supports(int id) { return id == PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID; }
    void withStations(LiveStockStations stations) {
        check();
        if(this.stations!=null)throw new IllegalStateException("stations already bound");
        this.stations=Objects.requireNonNull(stations);
    }
    private java.util.function.Supplier<StockPlayVitals> cakeVitals;
    private StockBlockLoot cakeLoot;
    private java.util.function.BooleanSupplier cakeDrops;
    void withCakeLoot(StockBlockLoot loot,java.util.function.BooleanSupplier drops){
        check();if(cakeLoot!=null)throw new IllegalStateException("cake loot already bound");
        cakeLoot=Objects.requireNonNull(loot);cakeDrops=Objects.requireNonNull(drops);
    }

    void withCakeVitals(java.util.function.Supplier<StockPlayVitals> vitals){
        check();if(cakeVitals!=null)throw new IllegalStateException("cake player status already bound");
        cakeVitals=Objects.requireNonNull(vitals);
    }
    void withBedUse(Predicate<PlayerBlockUse.Interaction<Stack>> handler) {
        check();if(bedUse!=null)throw new IllegalStateException("bed use already bound");
        bedUse=Objects.requireNonNull(handler);
    }
    void withAnchorUse(Predicate<PlayerBlockUse.Interaction<Stack>> handler) {
        check();if(anchorUse!=null)throw new IllegalStateException("anchor use already bound");
        anchorUse=Objects.requireNonNull(handler);
    }
    void withPlacement(PreparedWorldPlay.BlockPlacementHandler handler) {
        check();if(placement!=null)throw new IllegalStateException("placement already bound");
        placement=Objects.requireNonNull(handler);
    }

    boolean supportsAirUse(Hand hand,Stack held){
        check();String item=StockItemData.name(held.item());
        return item.equals("minecraft:snowball")||item.equals("minecraft:map")||hand==Hand.MAIN&&buckets.supports(held);
    }
    /** Instant snowball use and the main-hand bucket raycast. */
    boolean bucketInAir(Hand hand,Snapshot current,Consumer<byte[]> send,Predicate<calcite.world.ChunkPos> visible){
        return bucketInAir(hand,current,send,visible,null);
    }
    boolean bucketInAir(Hand hand,Snapshot current,Consumer<byte[]> send,Predicate<calcite.world.ChunkPos> visible,String chargedGroup){
        check();
        if(hand==null||!current.loaded()||current.awaitingTeleport()||!current.profile().body().alive())return false;
        var mode=current.profile().mode();
        if(mode==calcite.game.AuthoritativeMovement.Mode.SPECTATOR)return false;
        var carried=inventory.inventory();
        int slot=hand==Hand.OFF?45:36+inventory.selected();
        var held=carried.menuSlot(slot);
        if(held==null||inventory.cooling(held)&&!StockPlayInventoryOwner.cooldownGroup(held,calcite.game.StockConsumables.cooldown(held)).equals(chargedGroup))return false;
        if(StockItemData.name(held.item()).equals("minecraft:map"))return emptyMapInAir(hand,current,held,slot,send);
        if(StockItemData.name(held.item()).equals("minecraft:snowball")){
            if(items==null)return false;
            try{
                if(exactSnowball(hand,current,held,slot,send,chargedGroup))return true;
                if(!items.launchSnowball(playerId,held,current,java.util.concurrent.ThreadLocalRandom.current()))return false;
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            inventory.countUsed(held.item());
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE){
                if(!Objects.equals(carried.menuSlot(slot),held))
                    throw new IllegalStateException("snowball changed during launch");
                carried.setMenuSlot(slot,held.count()==1?null:new Stack(held.item(),held.count()-1,held.patch()));
            }
            inventory.startUseCooldown(held,send,chargedGroup);
            send.accept(inventory.contentPacket());
            return true;
        }
        if(hand!=Hand.MAIN||mode==calcite.game.AuthoritativeMovement.Mode.ADVENTURE||!buckets.supports(held))return false;
        var body=current.profile().body();
        var feet=current.position();
        var from=new calcite.game.Vec3(feet.x(),feet.y()+body.pose().eyeHeight(body.scale()),feet.z());
        double yaw=Math.toRadians(current.facing().yaw()),pitch=Math.toRadians(current.facing().pitch()),range=4.5;
        var to=new calcite.game.Vec3(from.x()-Math.sin(yaw)*Math.cos(pitch)*range,
                from.y()-Math.sin(pitch)*range,from.z()+Math.cos(yaw)*Math.cos(pitch)*range);
        var fluidMode=StockItemData.name(inventory.held().item()).equals("minecraft:bucket")
                ?calcite.game.BlockRaycast.FluidMode.SOURCE_ONLY:calcite.game.BlockRaycast.FluidMode.NONE;
        var trace=calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public List<Aabb> boxes(BlockPos at,calcite.game.BlockRaycast.ShapeKind kind){
                var state=world.state(at);
                if(state.isEmpty())return List.of(new Aabb(0,0,0,1,1,1));
                int id=state.getAsInt();
                if(air(id))return List.of();
                String name=VanillaWorldRegistries.v26_4_1().commandText(id);
                if(name.startsWith("minecraft:water[")||name.startsWith("minecraft:lava["))return List.of();
                var boxes=shapes.byState(id).boxes();
                return boxes.isEmpty()?List.of(new Aabb(0,0,0,1,1,1)):boxes;
            }
            public double fluidHeight(BlockPos at,calcite.game.BlockRaycast.FluidMode kind){
                return blocks.bucketFluidHeight(at,kind);
            }
        },from,to,calcite.game.BlockRaycast.ShapeKind.OUTLINE,fluidMode);
        if(trace.missed())return false;
        var pos=trace.block();var state=world.state(pos);
        if(state.isEmpty())return false;
        var face=PlayerBlockUse.Face.valueOf(trace.face().name());
        var hit=new PlayerBlockUse.Hit(0,pos,hand,face,trace.point(),false);
        var view=new World().player();
        var click=new PlayerBlockUse.Interaction<>(hit,view,state.getAsInt(),inventory.held(),null,false);
        Predicate<BlockPos> allowed=at->border.test(at)&&!protectedAt.test(at)
                &&visible.test(new calcite.world.ChunkPos(at.x()>>4,at.z()>>4));
        boolean used=buckets.use(click,mode==calcite.game.AuthoritativeMovement.Mode.CREATIVE,
                minY,maxY,allowed,true,send);
        if(used){
            inventory.startUseCooldown(held,send,chargedGroup);
            if(buckets.usedNative()){
                inventory.ingress().repair(send);
                stockBucketSwing.accept(hand);
                return true;
            }
            send.accept(inventory.contentPacket());
            var neighbor=face.neighbor(pos);
            if(allowed.test(pos))world.state(pos).ifPresent(s->send.accept(PlayDiggingBinding.blockUpdate(pos,s)));
            if(allowed.test(neighbor))world.state(neighbor).ifPresent(s->send.accept(PlayDiggingBinding.blockUpdate(neighbor,s)));
        }
        return used;
    }

    /** A survival START_DESTROY_BLOCK hits the note without retuning it. */
    boolean hitNote(BlockPos pos,int state){
        check();
        if(!blocks.name(state).equals("minecraft:note_block"))return false;
        blocks.notes.play(pos,state);
        return true;
    }

    void inheritAcknowledgement(LiveBlockUseIngress previous) {
        check(); previous.check();
        pending = Math.max(pending, previous.pending);
        previous.pending = -1;
    }
    void acknowledgeSequence(int sequence){check();if(sequence>=0)pending=Math.max(pending,sequence);}

    /** Flush the shared prediction acknowledgement at the beginning of the next owner turn. */
    public void beginTick(Consumer<byte[]> send) {
        check();
        if (pending >= 0) { send.accept(PlayDiggingBinding.ack(pending)); pending = -1; }
    }
    public void receive(byte[] body, Consumer<byte[]> send, Predicate<calcite.world.ChunkPos> visible)
            throws ProtocolException {
        check();
        if (output != null) throw new IllegalStateException("nested block use");
        var packet = PlayBlockUsePackets.read(body);
        if (packet.direction() < 0 || packet.direction() > 5 || packet.hand() < 0 || packet.hand() > 1)
            throw new ProtocolException("invalid block use face or hand");
        output = Objects.requireNonNull(send); sent = Objects.requireNonNull(visible);
        try { binding.receive(body); }
        finally { output = null; sent = null;stripOffhand=false;cauldronHands=false; }
    }
    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("block use belongs to its player owner");
    }
    private final class World implements PlayerBlockUse.World<Stack,Void> {
        @Override public PlayerBlockUse.View player() {
            var current = motion.get();
            var body = current.profile().body();
            return new PlayerBlockUse.View(0, current.loaded() && body.alive(), current.position(), body.pose(),
                    body.scale(), 4.5, current.profile().mode(), current.awaitingTeleport(), sneaking.getAsBoolean(), false);
        }
        @Override public void prepareHeldInteraction(PlayerBlockUse.Hit hit){
            // Expose the actual second hand only for these already verified
            // current stock block interactions, not for general use.
            stripOffhand=false;
            cauldronHands=playerEntity>=0&&StockCauldronUse.handles(world.state(hit.pos()).orElse(-1));
            if(cauldronHands||hit.hand()!=Hand.OFF||playerEntity<0)return;
            var actual=inventory.inventory().menuSlot(45);
            if(stockMealSwing!=null&&StockBoneMeal.candidate(actual)&&blocks.handlesStockMeal(world.state(hit.pos()).orElse(-1))){
                stripOffhand=true;return;
            }
            if(StockSoilTool.handles(world.state(hit.pos()).orElse(-1))&&StockSoilTool.candidate(actual)){
                stripOffhand=true;return;
            }
            if(blocks.stockCopperToolsActive()&&StockCopperTools.handles(world.state(hit.pos()).orElse(-1))&&StockCopperTools.candidate(actual)){
                stripOffhand=true;return;
            }
            int clicked=world.state(hit.pos()).orElse(-1);
            if(blocks.stockShearsBlockActive()&&StockShearsBlock.candidate(actual)&&(StockShearsBlock.pumpkin(clicked)||StockShearsBlock.grown(clicked)>=0)){
                stripOffhand=true;return;
            }
            stripOffhand=StockAxeStrip.plan(world.state(hit.pos()).orElse(-1),actual,Hand.OFF,
                    actual,player().shift(),player().mode())>=0;
        }
        @Override public Stack held(Hand hand) {
            return hand==Hand.MAIN?inventory.held():(stripOffhand||cauldronHands)?inventory.inventory().menuSlot(45):null;
        }
        @Override public java.util.OptionalInt blockAt(int dimension, BlockPos pos) { return world.state(pos); }
        @Override public int minimumY(int dimension) { return minY; }
        @Override public int maximumY(int dimension) { return maxY - 1; }
        @Override public String itemId(Stack stack) { return stack == null ? "" : StockItemData.name(stack.item()); }
        @Override public boolean cooling(Stack stack) { return inventory.cooling(stack); }
        @Override public void afterItemUse(Hand hand,Stack original) { inventory.startUseCooldown(original,output); }
        @Override public Void preparePlacement(PlayerBlockUse.Interaction<Stack> click) { return null; }
        @Override public BlockResult useWithItem(PlayerBlockUse.Interaction<Stack> click, Void unused, PlayerBlockUse.Effects<Stack> effects) {
            if(StockShearsBlock.pumpkin(click.state())&&StockShearsBlock.candidate(click.held())){
                if(!motion.get().profile().body().alive())return BlockResult.REFUSED;
                return blocks.carveStockPumpkin(click.hit().pos(),click.state(),click.held(),click.hit().hand(),click.hit().face(),
                        motion.get().facing().yaw(),player().mode(),playerEntity,playerId,inventory,items,cakeLoot,
                        stockRocketOwners==null?java.util.Set.of(playerId):stockRocketOwners.get());
            }
            if(cauldronHands&&StockCauldronUse.handles(click.state()))
                return blocks.useStockCauldron(click.hit().pos(),click.state(),click.held(),click.hit().hand(),
                        player().mode(),inventory,effects);
            if(StockCakeBites.candleCake(click.state())&&click.held()!=null){
                var held=StockItemData.name(click.held().item());
                // Native CandleCakeBlock lets ignition items pass directly to
                // the item's own action, not through the cake eating hook.
                if(held.equals("minecraft:flint_and_steel")||held.equals("minecraft:fire_charge"))return BlockResult.PASS;
            }
            if(StockBerryHarvest.sweet(click.state())&&StockBerryHarvest.age(click.state())<3
                    &&click.held()!=null&&StockItemData.name(click.held().item()).equals("minecraft:bone_meal"))
                return BlockResult.PASS;
            if(click.hit().hand()==Hand.MAIN&&StockLecternPlacement.empty(click.state())){
                var result=blocks.insertLecternBook(click.hit().pos(),click.state(),click.held(),player().mode(),inventory);
                if(result!=BlockResult.EMPTY)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&StockChiseledBookshelf.handles(click.state())){
                var result=blocks.useChiseledBookshelf(click.hit(),click.state(),click.held(),player().mode(),inventory,false,effects);
                if(result!=BlockResult.EMPTY)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&StockStatuePose.handles(click.state())){
                var result=blocks.cycleStatuePose(click.hit().pos(),click.state(),click.held(),player().mode(),inventory);
                if(result!=BlockResult.EMPTY)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&click.state()==StockCakeCandles.WHOLE){
                var result=blocks.candleOnCake(click.hit().pos(),click.state(),click.held(),player().mode(),inventory);
                if(result!=BlockResult.EMPTY)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&click.held()==null&&blocks.manualExtinguish(click.hit().pos(),
                    click.state(),click.hit().location().y(),player().mode()))return BlockResult.DONE;
            if(click.hit().hand()==Hand.MAIN&&StockFlowerPots.handles(click.state())){
                var result=blocks.fillFlowerPot(click.hit().pos(),click.state(),click.held(),player().mode(),inventory,effects);
                if(result!=BlockResult.EMPTY)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&blocks.name(click.state()).equals("minecraft:composter")){
                var fed=blocks.feedComposter(click.hit().pos(),click.held(),player().mode(),inventory);
                if(fed!=BlockResult.EMPTY)return fed;
            }
            if(blocks.name(click.state()).equals("minecraft:note_block")
                    &&click.hit().face()==PlayerBlockUse.Face.UP&&click.held()!=null
                    &&LiveNoteBlocks.head(StockItemData.name(click.held().item())))return BlockResult.PASS;
            var charges=PlayerAnchorUse.charges(click.state());
            if(anchorUse!=null&&charges.isPresent()&&charges.getAsInt()<4&&click.held()!=null
                    &&StockItemData.name(click.held().item()).equals("minecraft:glowstone")
                    &&anchorUse.test(click))return BlockResult.DONE;
            return BlockResult.EMPTY;
        }
        @Override public BlockResult useWithoutItem(PlayerBlockUse.Interaction<Stack> click, Void unused, PlayerBlockUse.Effects<Stack> effects) {
            if(click.hit().hand()==Hand.MAIN&&StockChiseledBookshelf.handles(click.state())){
                var result=blocks.useChiseledBookshelf(click.hit(),click.state(),click.held(),player().mode(),inventory,true,effects);
                if(result!=BlockResult.PASS)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&blocks.quietEmptyLectern(click.state(),player().mode()))return BlockResult.DONE;
            if(click.hit().hand()==Hand.MAIN&&StockBerryHarvest.next(click.state())>=0){
                var result=blocks.harvestBerries(click.hit().pos(),click.state(),player().mode(),items,cakeLoot,cakeDrops);
                if(result!=BlockResult.PASS)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&blocks.name(click.state()).equals("minecraft:composter")){
                var result=blocks.harvestComposter(click.hit().pos(),click.state(),player().mode(),items);
                if(result!=BlockResult.PASS)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&cakeVitals!=null&&StockCakeBites.candleCake(click.state())){
                var result=blocks.eatCandleCake(click.hit().pos(),click.state(),player().mode(),inventory,cakeVitals.get(),items,cakeLoot,cakeDrops);
                if(result!=BlockResult.PASS)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&cakeVitals!=null&&StockCakeBites.handles(click.state())){
                var result=blocks.eatPlainCake(click.hit().pos(),click.state(),player().mode(),inventory,cakeVitals.get());
                if(result!=BlockResult.PASS)return result;
            }
            if(click.hit().hand()==Hand.MAIN&&StockFlowerPots.handles(click.state())){
                var result=blocks.emptyFlowerPot(click.hit().pos(),click.state(),player().mode(),inventory,effects);
                if(result!=BlockResult.PASS)return result;
            }
            if(anchorUse!=null&&PlayerAnchorUse.charges(click.state()).isPresent()&&anchorUse.test(click))return BlockResult.DONE;
            if(bedUse!=null&&bedUse.test(click))return BlockResult.DONE;
            if(blocks.name(click.state()).equals("minecraft:note_block")&&blocks.useNote(click.hit().pos())) {
                inventory.countCustom("tune_noteblock");
                return BlockResult.DONE;
            }
            if (click.state() == craftingTable) {
                var pos = click.hit().pos();
                try {
                    return inventory.openTable(() -> tableValid(pos), output) ? BlockResult.DONE : BlockResult.PASS;
                } catch (calcite.wire.ProtocolException failure) { throw new UncheckedIOException(failure); }
            }
            var pos=click.hit().pos();
            try {
                if(openStation(pos,click.state()))return BlockResult.DONE;
                if(openStorage(pos,click.state()))return BlockResult.DONE;
            } catch(calcite.wire.ProtocolException failure) { throw new UncheckedIOException(failure); }
            if(blocks.name(click.state()).equals("minecraft:daylight_detector")&&blocks.useDaylight(pos,player().mode()))return BlockResult.DONE;
            boolean mayBuild=player().mode()==calcite.game.AuthoritativeMovement.Mode.SURVIVAL
                    ||player().mode()==calcite.game.AuthoritativeMovement.Mode.CREATIVE;
            return blocks.useDoor(pos,playerEntity) || blocks.useFenceGate(pos,motion.get().facing().yaw(),playerEntity) || blocks.useTrapdoor(pos,playerEntity) || blocks.useLever(pos) || blocks.useButton(pos,playerEntity)
                    || mayBuild&&(blocks.useRepeater(pos)||blocks.useComparator(pos,playerEntity)) ? BlockResult.DONE : BlockResult.PASS;
        }
        @Override public boolean openSpectatorMenu(PlayerBlockUse.Hit hit,int state){
            try{return openStorage(hit.pos(),state);}
            catch(ProtocolException failure){throw new UncheckedIOException(failure);}
        }
        @Override public boolean blockItem(Stack stack) {
            return stack != null && (cubes.containsKey(stack.item()) || ordinaryObserver(stack)
                    || LiveNoteBlocks.head(StockItemData.name(stack.item()))||blocks.redstoneItem(StockItemData.name(stack.item())));
        }
        @Override public boolean useItem(PlayerBlockUse.Interaction<Stack> click, Void unused, PlayerBlockUse.Effects<Stack> effects) {
            if(StockBoneMeal.candidate(click.held())&&blocks.handlesStockMeal(click.state()))return directBoneMeal(click,effects);
            if(click.held()!=null&&StockItemData.name(click.held().item()).equals("minecraft:filled_map")&&
                    TicketedStockChunks.stockBannerDye(click.state())>=0)return mapOnBanner(click);
            if(click.hit().hand()==Hand.MAIN&&click.held()!=null&&StockItemData.name(click.held().item()).equals("minecraft:flint_and_steel")
                    &&blocks.flintLight(click.hit().pos(),click.state(),click.held(),player().mode(),inventory))return true;
            if(click.hit().hand()==Hand.MAIN&&click.held()!=null&&StockItemData.name(click.held().item()).equals("minecraft:fire_charge")
                    &&blocks.chargeLight(click.hit().pos(),click.state(),click.held(),player().mode(),inventory))return true;
            if(StockShearsBlock.grown(click.state())>=0&&StockShearsBlock.candidate(click.held()))
                return motion.get().profile().body().alive()&&blocks.cropStockHead(click.hit().pos(),click.state(),click.held(),click.hit().hand(),
                        player().mode(),playerEntity,playerId,inventory);
            if(StockSoilTool.handles(click.state())&&StockSoilTool.candidate(click.held())&&
                    blocks.transformStockSoil(click.hit().pos(),click.state(),click.held(),click.hit().hand(),click.hit().face(),
                            inventory.inventory().menuSlot(45),click.player().shift(),player().mode(),playerEntity,playerId,
                            inventory,items,cakeLoot,cakeDrops,stockRocketOwners==null?java.util.Set.of(playerId):stockRocketOwners.get()))return true;
            if(StockAxeStrip.target(click.state())>=0&&blocks.stripAxe(click.hit().pos(),click.state(),click.held(),
                    click.hit().hand(),inventory.inventory().menuSlot(45),click.player().shift(),player().mode(),
                    playerEntity,playerId,inventory))return true;
            if(blocks.stockCopperToolsActive()&&StockCopperTools.handles(click.state())&&StockCopperTools.candidate(click.held()))
                return motion.get().profile().body().alive()&&blocks.transformStockCopper(click.hit().pos(),click.state(),click.held(),click.hit().hand(),
                        inventory.inventory().menuSlot(45),click.player().shift(),player().mode(),playerEntity,playerId,inventory);
            if(click.hit().hand()==Hand.MAIN&&LiveCopperTrapdoorTransforms.handles(click.state())&&blocks.copperTrapdoorItem(click.hit().pos(),click.held(),
                    player().mode(),playerEntity,inventory))return true;
            if (click.hit().hand()==Hand.MAIN && click.held()!=null
                    && StockItemData.name(click.held().item()).equals("minecraft:firework_rocket")) {
                var current=motion.get();
                if(items==null||!Objects.equals(click.held(),inventory.held())||current.profile().body().gliding())return false;
                var hit=click.hit();var point=hit.location();var p=hit.pos();var neighbor=hit.face().neighbor(p);
                var at=new calcite.game.Vec3(point.x()+(neighbor.x()-p.x())*.15,
                        point.y()+(neighbor.y()-p.y())*.15,point.z()+(neighbor.z()-p.z())*.15);
                if(at.y()<minY||at.y()>=maxY||!border.test(neighbor)||protectedAt.test(neighbor)||!visible(neighbor))return false;
                try {
                    if(exactGroundRocket(click.held(),at,current)){effects.quiet();return true;}
                    if(!items.launchOwnedFirework(playerId,click.held(),at,java.util.concurrent.ThreadLocalRandom.current()))return false;
                } catch(IOException failure){throw new UncheckedIOException(failure);}
                if(player().mode()!=calcite.game.AuthoritativeMovement.Mode.CREATIVE && !inventory.consumeHeld(click.held()))
                    throw new IllegalStateException("held firework changed during launch");
                output.accept(inventory.contentPacket());
                return true;
            }
            if (click.hit().hand() != Hand.MAIN || !blockItem(click.held()) || !Objects.equals(click.held(), inventory.held()))
                return false;
            var hit = click.hit(); var p = hit.pos(); var at = hit.face().neighbor(p);
            if (air(click.state()) || !onFace(hit) || at.y() < minY || at.y() >= maxY || !border.test(at) || protectedAt.test(at)
                    || !visible(at)) return false;
            var state = world.state(at);
            if (state.isEmpty() || !air(state.getAsInt())) return false;
            String item=StockItemData.name(click.held().item());
            boolean head=LiveNoteBlocks.head(item);
            boolean gate=LiveBlockUpdates.fenceGateItem(item);
            if(gate&&(!click.held().patch().isEmpty()||player().mode()==calcite.game.AuthoritativeMovement.Mode.ADVENTURE))return false;
            if(head&&(hit.face()!=PlayerBlockUse.Face.UP||player().mode()==calcite.game.AuthoritativeMovement.Mode.ADVENTURE))return false;
            var currentMotion=motion.get();
            Integer placed=cubes.get(click.held().item());
            Map<String,calcite.wire.NbtCodec.Tag> skull=Map.of();
            if(head){
                placed=blocks.floorHead(item,at,currentMotion.facing().yaw());
                var fields=new HashMap<String,calcite.wire.NbtCodec.Tag>();
                // Do not consume an item whose patched components cannot be represented by this skull owner.
                try {
                    var saved=StockItemData.toSavedPlay(click.held());
                    if(saved==null)return false;
                    if(saved.children().get("components") instanceof CompoundTag components)
                        for(var entry:components.children().entrySet()){
                            String key=entry.getKey();
                            if(key.equals("minecraft:profile")||key.equals("minecraft:note_block_sound")||key.equals("minecraft:custom_name"))
                                fields.put(key.substring(10),entry.getValue());
                            else return false;
                        }
                }catch(ProtocolException bad){return false;}
                skull=Map.copyOf(fields);
                for(var box:shapes.byState(placed).boxes()){
                    var moved=new Aabb(box.minX()+at.x(),box.minY()+at.y(),box.minZ()+at.z(),
                            box.maxX()+at.x(),box.maxY()+at.y(),box.maxZ()+at.z());
                    if(moved.intersects(currentMotion.box())||!noEntityCollision.test(moved))return false;
                }
            }else{
                var cube = new Aabb(at.x(), at.y(), at.z(), at.x()+1, at.y()+1, at.z()+1);
                if(cube.intersects(currentMotion.box())||!noEntityCollision.test(cube))return false;
                if(item.equals("minecraft:note_block"))placed=blocks.noteInstrument(at,placed);
            }
            if(ordinaryObserver(click.held()))placed=observerState(currentMotion.facing());
            if(placed==null||gate) {
                var stateForPlacement=blocks.redstonePlacement(StockItemData.name(click.held().item()),at,
                        hit.face(),currentMotion.facing().yaw());
                if(stateForPlacement.isEmpty())return false;
                placed=stateForPlacement.getAsInt();
            }
            if(gate){
                // Keep the existing full-cube preflight for possible plugin cube
                // substitution, and additionally check the actual gate collision
                // (closed gates can extend above the ordinary cube).
                for(var box:shapes.byState(placed).boxes()){
                    var moved=new Aabb(box.minX()+at.x(),box.minY()+at.y(),box.minZ()+at.z(),
                            box.maxX()+at.x(),box.maxY()+at.y(),box.maxZ()+at.z());
                    if(moved.intersects(currentMotion.box())||!noEntityCollision.test(moved))return false;
                }
            }
            if(placement!=null) {
                try {
                    var decision=placement.decide(at,p,placed);
                    // Only ordinary known full-cube substitutions can use the already checked collision path.
                    if(decision.cancelled()||decision.state()!=placed&&(head||!cubes.containsValue(decision.state()))) {
                        world.state(at).ifPresent(s->output.accept(PlayDiggingBinding.blockUpdate(at,s)));
                        return false;
                    }
                    placed=decision.state();
                } catch(IOException failure){throw new UncheckedIOException(failure);}
                var current=world.state(at);
                if(current.isEmpty()||!air(current.getAsInt())||!Objects.equals(click.held(),inventory.held())) {
                    current.ifPresent(s->output.accept(PlayDiggingBinding.blockUpdate(at,s)));
                    return false;
                }
            }
            try {
                if ((head?world.placeSkull(at,placed,skull):world.replace(at,placed)).isEmpty()) return false;
            } catch (IOException failure) { throw new UncheckedIOException(failure); }
            blocks.placed(at,placed);
            if (player().mode() != calcite.game.AuthoritativeMovement.Mode.CREATIVE && !inventory.consumeHeld(click.held()))
                throw new IllegalStateException("held stock changed during placement");
            inventory.countUsed(click.held().item());
            placedState.accept(at,VanillaWorldRegistries.v26_4_1().commandText(placed));
            if(placementObserver!=null&&listensForPlacement.getAsBoolean()){
                // Native block_placed runs after the accepted edit and the
                // held stack has been consumed. Neighbour/placement callbacks
                // may change properties, remove the block or replace its type.
                var live=world.state(at);var registry=VanillaWorldRegistries.v26_4_1();
                if(live.isPresent()&&!air(live.getAsInt())&&registry.blockType(live.getAsInt())==registry.blockType(placed))
                    placementObserver.placed(at,p,live.getAsInt(),hit.hand(),item);
            }
            return true;
        }
        @Override public boolean hidden(int dimension, BlockPos pos) { return !visible(pos); }
        @Override public boolean withinBorder(int dimension, BlockPos pos) { return border.test(pos); }
        @Override public boolean spawnProtected(int dimension, BlockPos pos) { return protectedAt.test(pos); }
        @Override public void acknowledge(int sequence) { pending = Math.max(pending, sequence); }
        @Override public void sendBlockIn(int dimension, BlockPos pos) {
            if (visible(pos)) world.state(pos).ifPresent(state -> output.accept(PlayDiggingBinding.blockUpdate(pos, state)));
        }
        @Override public void sendInventory() { output.accept(inventory.contentPacket()); }
        @Override public void swingAndReset(Hand hand, PlayerBlockUse.Swing animation, boolean self) { swing.accept(hand); }
    }
    private boolean ordinaryObserver(Stack stack) {
        return stack.item()==observerItem&&stack.patch().stream().noneMatch(
                change->change.component()==Component.BLOCK_STATE&&change.value()!=null);
    }
    private static int observerState(Angles look) {
        float radians=(float)(Math.PI/180.0);
        float pitch=look.pitch()*radians,yaw=-look.yaw()*radians;
        float pitchSin=placementTrig(pitch,false),pitchCos=placementTrig(pitch,true);
        float yawSin=placementTrig(yaw,false),yawCos=placementTrig(yaw,true);
        boolean positiveX=yawSin>0f,positiveY=pitchSin<0f,positiveZ=yawCos>0f;
        float xYaw=positiveX?yawSin:-yawSin,zYaw=positiveZ?yawCos:-yawCos;
        float y=positiveY?-pitchSin:pitchSin;
        boolean alongX=xYaw>zYaw;
        float horizontal=(alongX?xYaw:zYaw)*pitchCos;
        String facing;
        if(y>horizontal)facing=positiveY?"up":"down";
        else if(alongX)facing=positiveX?"east":"west";
        else facing=positiveZ?"south":"north";
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:observer"),
                "properties",new CompoundTag(Map.of("facing",new StringTag(facing),"powered",new StringTag("false"))))));
    }
    private static float placementTrig(double angle,boolean cosine) {
        double scale=10430.378350470453;
        int step=(int)((long)(Math.abs(angle)*scale+(cosine?16384.0:0.0)+0.5)&65535);
        float value=switch(step) {
            case 0,32768 -> 0f;
            case 16384 -> 1f;
            case 49152 -> -1f;
            default -> (float)StrictMath.sin(step/scale);
        };
        return !cosine&&angle<0.0?-value:value;
    }
    private boolean visible(BlockPos at) {
        return sent.test(new calcite.world.ChunkPos(at.x() >> 4, at.z() >> 4));
    }
    private boolean tableValid(BlockPos at) {
        return blockValid(at,craftingTable);
    }
    private boolean blockValid(BlockPos at,int expected) {
        var m = motion.get(); var body = m.profile().body();
        return m.loaded() && !m.awaitingTeleport() && body.alive()
                && m.profile().mode() != calcite.game.AuthoritativeMovement.Mode.SPECTATOR
                && world.state(at).orElse(-1) == expected
                && Mining.blockInReach(at, m.position(), body.pose(), body.scale(), 4.5, 1.0);
    }
    private static String property(String state,String key) {
        int at=state.indexOf(key+"=");
        if(at<0)return "";
        int start=at+key.length()+1,end=start;
        while(end<state.length()&&state.charAt(end)!=','&&state.charAt(end)!=']')end++;
        return state.substring(start,end);
    }
    private boolean openStation(BlockPos pos,int state)throws ProtocolException {
        if(stations==null)return false;
        var registry=VanillaWorldRegistries.v26_4_1();
        String block=registry.commandText(state).split("\\[",2)[0];
        StockStationMenu.Kind kind=switch(block) {
            case "minecraft:furnace" -> StockStationMenu.Kind.FURNACE;
            case "minecraft:blast_furnace" -> StockStationMenu.Kind.BLAST_FURNACE;
            case "minecraft:smoker" -> StockStationMenu.Kind.SMOKER;
            case "minecraft:brewing_stand" -> StockStationMenu.Kind.BREWING_STAND;
            case "minecraft:smithing_table" -> StockStationMenu.Kind.SMITHING;
            case "minecraft:cartography_table" -> StockStationMenu.Kind.CARTOGRAPHY;
            case "minecraft:stonecutter" -> StockStationMenu.Kind.STONECUTTER;
            default -> null;
        };
        if(kind==null)return false;
        return inventory.openStation(stations,pos,kind,()->{
            int current=world.state(pos).orElse(-1);
            return current>=0 && registry.commandText(current).split("\\[",2)[0].equals(block)
                    && blockValid(pos,current);
        },output);
    }
    private StockBlockLoot seededPendingChestLoot;
    void withStockPendingChestLoot(StockBlockLoot loot){
        check();if(seededPendingChestLoot!=null)throw new IllegalStateException("pending chest loot already bound");
        seededPendingChestLoot=Objects.requireNonNull(loot);
    }
    private boolean fillPendingChest(BlockPos pos,int state)throws IOException{
        var m=motion.get();
        if(seededPendingChestLoot==null||playerEntity<0||items==null||m.profile().mode()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR||
                !blockValid(pos,state)||!visible(pos)||protectedAt.test(pos)||!border.test(pos)||!world.stablePassiveSupport())return false;
        var above=world.state(pos.offset(0,1,0));
        if(above.isEmpty()||blocks.conductor(above.getAsInt(),pos.offset(0,1,0))||
                !blocks.quietStockChestLoot(pos)||!items.stockChestCatClear(pos))return false;
        return world.fillStockPendingChest(pos,state,seededPendingChestLoot);
    }
    private boolean openStorage(BlockPos pos,int state)throws ProtocolException {
        var registry=VanillaWorldRegistries.v26_4_1();
        String text=registry.commandText(state);
        String block=text.split("\\[",2)[0];
        StockStorageMenu.Kind kind=switch(block) {
            case "minecraft:chest","minecraft:trapped_chest" -> StockStorageMenu.Kind.CHEST;
            case "minecraft:barrel" -> StockStorageMenu.Kind.BARREL;
            case "minecraft:hopper" -> StockStorageMenu.Kind.HOPPER;
            case "minecraft:dispenser" -> StockStorageMenu.Kind.DISPENSER;
            case "minecraft:dropper" -> StockStorageMenu.Kind.DROPPER;
            default -> block.endsWith("shulker_box")?StockStorageMenu.Kind.SHULKER:null;
        };
        if(kind==null)return false;
        var parts=new java.util.ArrayList<BlockPos>();
        var states=new java.util.ArrayList<Integer>();
        parts.add(pos);states.add(state);
        if(kind==StockStorageMenu.Kind.CHEST) {
            var above=world.state(pos.offset(0,1,0));
            if(above.isPresent()&&blocks.conductor(above.getAsInt(),pos.offset(0,1,0)))return false;
            String type=property(text,"type"),facing=property(text,"facing");
            if(type.equals("left")||type.equals("right")) {
                int dx=0,dz=0;
                switch(facing) {
                    case "north" -> dx=1;
                    case "south" -> dx=-1;
                    case "east" -> dz=1;
                    case "west" -> dz=-1;
                    default -> {return false;}
                }
                if(type.equals("right")){dx=-dx;dz=-dz;}
                var neighbor=pos.offset(dx,0,dz);
                var other=world.state(neighbor);
                if(other.isEmpty())return false;
                String otherText=registry.commandText(other.getAsInt());
                if(otherText.split("\\[",2)[0].equals(block)&&property(otherText,"facing").equals(facing)
                        &&property(otherText,"type").equals(type.equals("left")?"right":"left")){
                    var roof=world.state(neighbor.offset(0,1,0));
                    if(roof.isPresent()&&blocks.conductor(roof.getAsInt(),neighbor.offset(0,1,0)))return false;
                    String expectedKind=calcite.world.LiveChunkEditor.countedId(other.getAsInt());
                    if(world.blockEntity(neighbor).filter(e->new StringTag(expectedKind).equals(e.children().get("id"))).isPresent()){
                        // Native DoubleBlockCombiner: right's inventory and opener event precede left's.
                        if(type.equals("right")) {parts.add(neighbor);states.add(other.getAsInt());}
                        else {parts.add(0,neighbor);states.add(0,other.getAsInt());}
                        kind=StockStorageMenu.Kind.DOUBLE_CHEST;
                    }
                }
            }
        }
        var expected=List.copyOf(states);
        var positions=List.copyOf(parts);
        StockPlayInventoryOwner.PendingChestFill fill=seededPendingChestLoot!=null&&kind==StockStorageMenu.Kind.CHEST&&
                block.equals("minecraft:chest")&&property(text,"type").equals("single")?()->fillPendingChest(pos,state):null;
        return inventory.openStorage(world,positions,kind,()->{
            var m=motion.get();var body=m.profile().body();
            if(!m.loaded()||m.awaitingTeleport()||!body.alive()
                    ||!Mining.blockInReach(pos,m.position(),body.pose(),body.scale(),4.5,1.0))return false;
            for(int n=0;n<positions.size();n++){
                int observed=world.state(positions.get(n)).orElse(-1);
                if(observed==expected.get(n))continue;
                // Opening a barrel changes only its open bit, without changing its block entity.
                if(observed<0||!block.equals("minecraft:barrel")
                        ||blocks.with(observed,"open","false")!=blocks.with(expected.get(n),"open","false"))return false;
            }
            return true;
        },()->{
            var m=motion.get();
            return m.loaded()&&!m.awaitingTeleport()&&m.profile().body().alive()?calcite.game.PlayerPose.STANDING.box(m.position(),1):
                    new Aabb(Double.POSITIVE_INFINITY,0,0,Double.POSITIVE_INFINITY,0,0);
        },output,fill);
    }
    private static boolean air(int state) {
        String text = VanillaWorldRegistries.v26_4_1().commandText(state);
        return text.equals("minecraft:air") || text.equals("minecraft:cave_air") || text.equals("minecraft:void_air");
    }
    static boolean onFace(PlayerBlockUse.Hit hit) {
        var p = hit.pos(); var v = hit.location();
        double x = v.x()-p.x(), y = v.y()-p.y(), z = v.z()-p.z();
        double distance = switch (hit.face()) {
            case DOWN -> y; case UP -> 1-y; case NORTH -> z; case SOUTH -> 1-z; case WEST -> x; case EAST -> 1-x;
        };
        return Math.abs(distance) <= 1.0e-4 && x >= 0 && x <= 1 && y >= 0 && y <= 1 && z >= 0 && z <= 1;
    }
}
