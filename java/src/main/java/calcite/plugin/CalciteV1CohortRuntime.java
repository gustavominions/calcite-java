package calcite.plugin;

import calcite.plugin.*;
import calcite.command.StockCommandTree;
import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.PlayChatPresentation;
import calcite.wire.CommandTreePacket;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;

/** Owner-thread adapter for an authenticated, single-owner cohort. Modules are operator-approved inputs. */
public final class CalciteV1CohortRuntime implements PreparedCohortService.AfterTick {
    public record Module(String id, long granted, long features, CalciteV1PluginRuntime.Factory factory) {
        public Module { Objects.requireNonNull(id); Objects.requireNonNull(factory); }
    }

    private final List<Module> modules;
    private final Map<String,Module> reloadableMenus=new LinkedHashMap<>();
    private final Map<String,Module> pendingMenuReloads=new LinkedHashMap<>();
    private boolean reloadQueueClosed;
    /** Trusted local operator path only. Same configured ID/grant/features/requested caps;
     * factory owns immutable prevalidated bytes and manifests, not a mutable file path. */
    public synchronized boolean queueTrustedMenuReload(Module replacement){
        Objects.requireNonNull(replacement);
        var old=reloadableMenus.get(replacement.id());
        if(reloadQueueClosed||old==null||old.granted()!=replacement.granted()||old.features()!=replacement.features()
                ||!(old.factory() instanceof CalciteV1PluginRuntime.StockMenuFactory prior)
                ||!(replacement.factory() instanceof CalciteV1PluginRuntime.StockMenuFactory fresh)
                ||fresh.version().isEmpty()||!fresh.ownerId().equals(replacement.id())
                ||fresh.requestedGrants()!=prior.requestedGrants()||fresh.version().equals(prior.version())
                ||pendingMenuReloads.containsKey(replacement.id()))return false;
        pendingMenuReloads.put(replacement.id(),replacement);return true;
    }
    private void reloadMenuBarrier(long tick)throws IOException{
        final List<CalciteV1CohortHost.MenuReload> ready;
        final Map<String,Module> arrivals;
        synchronized(this){
            if(pendingMenuReloads.isEmpty())return;
            arrivals=new LinkedHashMap<>(pendingMenuReloads);pendingMenuReloads.clear();
            var snapshot=new ArrayList<CalciteV1CohortHost.MenuReload>();
            // Configured owner order, as native readiness returns existing plugin indices.
            for(var entry:reloadableMenus.entrySet()){
                var replacement=arrivals.get(entry.getKey());if(replacement==null)continue;
                var old=(CalciteV1PluginRuntime.StockMenuFactory)entry.getValue().factory();
                if(old.version().equals(((CalciteV1PluginRuntime.StockMenuFactory)replacement.factory()).version()))continue;
                snapshot.add(new CalciteV1CohortHost.MenuReload(replacement.id(),replacement.granted(),replacement.features(),
                        (CalciteV1PluginRuntime.StockMenuFactory)replacement.factory(),old.version()));
            }
            ready=List.copyOf(snapshot);
        }
        var complete=host.reloadMenus(ready,tick);
        synchronized(this){for(String id:complete)reloadableMenus.put(id,arrivals.get(id));}
    }
    private final Path dataRoot;
    private final Map<String,String> language;
    private final PreparedCohortService.AfterTick next;
    private final Function<String, CalciteV1WorldBlocks.World> worldLevels;
    private PreparedCohortService.TicketedWorld openedWorld;
    private PreparedCohortService.PluginMessages messages;
    private PreparedCohortService.PluginPlayers playerControls;
    private int playerAttackKind=-1,thrownKind=-1,fireballKind=-1,mobAttackKind=-1;
    private final Map<UUID, Long> handles = new HashMap<>();
    private final Map<String, Long> worlds = new LinkedHashMap<>();
    private final Map<String, CalciteV1WorldBlocks.World> levels = new HashMap<>();
    private final Map<Long, UUID> identities = new HashMap<>();
    private final Map<UUID, PreparedCohortService.Player> online = new LinkedHashMap<>();
    private long nextPlayer = 1;
    private volatile boolean configurationStart,configurationChannels,playChannels;
    private CalciteV1CohortHost host;private CalciteV1VirtualMenus virtualMenus;
    private CalciteV1DataService data;
    private CalciteV1StockChunkRecords chunkRecords;
    private final java.util.List<Runnable> chunkListeners = new java.util.ArrayList<>();
    private Set<String> stockRoots;
    private Thread owner;
    private long tick;
    private boolean stopped;

    public CalciteV1CohortRuntime(List<Module> modules, Path dataRoot,
                                PreparedCohortService.AfterTick next) {
        this(modules, dataRoot, next, null);
    }

    /** Supply the live, owner-confined stock levels to enable regional world reads. */
    public CalciteV1CohortRuntime(List<Module> modules, Path dataRoot,
            PreparedCohortService.AfterTick next, Function<String, CalciteV1WorldBlocks.World> worldLevels) {
        this(modules,dataRoot,next,worldLevels,Map.of());
    }

    public CalciteV1CohortRuntime(List<Module> modules, Path dataRoot,
            PreparedCohortService.AfterTick next, Function<String, CalciteV1WorldBlocks.World> worldLevels,
            Map<String,String> language) {
        this.language = calcite.world.PackedStockLanguage.retain(language);
        this.modules = List.copyOf(modules);
        for(var module:this.modules)if(module.factory() instanceof CalciteV1PluginRuntime.StockMenuFactory factory
                &&!factory.version().isEmpty()&&module.id().equals(factory.ownerId()))
            reloadableMenus.put(module.id(),module);
        configurationStart=configurationChannels=playChannels=!modules.isEmpty();
        this.dataRoot = Objects.requireNonNull(dataRoot);
        this.next = Objects.requireNonNull(next);
        this.worldLevels = worldLevels;
    }

    @Override public void bindPluginMessages(PreparedCohortService.PluginMessages messages) {
        this.messages = Objects.requireNonNull(messages);
        next.bindPluginMessages(messages);
    }
    @Override public void bindPluginPlayers(PreparedCohortService.PluginPlayers players) {
        this.playerControls = Objects.requireNonNull(players);
        next.bindPluginPlayers(players);
    }

    @Override public void bindPluginDamageTypes(java.util.function.ToIntFunction<String> ids){
        playerAttackKind=Objects.requireNonNull(ids).applyAsInt("minecraft:player_attack");
        thrownKind=ids.applyAsInt("minecraft:thrown");fireballKind=ids.applyAsInt("minecraft:fireball");
        mobAttackKind=ids.applyAsInt("minecraft:mob_attack");
        next.bindPluginDamageTypes(ids);
    }
    private calcite.plugin.CalciteV1ConnectionPosts.Sink payloadSink;
    @Override public void bindPluginPayloads(calcite.plugin.CalciteV1ConnectionPosts.Sink sink){
        payloadSink=Objects.requireNonNull(sink);next.bindPluginPayloads(sink);
    }
    @Override public void worldOpened(PreparedCohortService.TicketedWorld world) throws IOException {
        if (owner == null) owner = Thread.currentThread();
        if (owner != Thread.currentThread() || stopped || host != null || openedWorld != null)
            throw new IllegalStateException("invalid plugin world binding phase");
        openedWorld = Objects.requireNonNull(world);
        next.worldOpened(world);
        for(String dimension:List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end")) {
            calcite.runtime.LiveItemEntities items;
            try{items=world.liveItems(dimension).orElse(null);}
            catch(IllegalArgumentException absent){continue;}
            if(items!=null) {
                items.projectileImpact(impact->{
                    try{return allowProjectileHit(dimension,impact);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                });
                items.naturalSpawn(spawn->{
                    try{return allowNaturalSpawn(dimension,spawn);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                });
                items.breedingSpawn(spawn->{
                    try{return allowBreedingSpawn(dimension,spawn);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                });
            }
        }
        // Start the bound host when the owner becomes ready, before the first tick is advanced.
        init(0);
        world.guestStockStateNotices(host.listensStockStateNotices());
        if(host.listensForEntityHeal()||host.listensForEntityDamage()&&(hasDamageType()||mobAttackKind>=0))for(String dimension:List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end")){
            calcite.runtime.LiveItemEntities items;
            try{items=world.liveItems(dimension).orElse(null);}
            catch(IllegalArgumentException absent){continue;}
            if(items!=null){
                if(host.listensForEntityHeal())chunkListeners.add(items.onResidentHeal(heal->residentHeal(dimension,heal)));
                if(hasDamageType()&&host.listensForEntityDamage())
                    chunkListeners.add(items.onResidentDamage(hit->residentDamage(dimension,hit)));
                if((mobAttackKind>=0||fireballKind>=0)&&host.listensForEntityDamage())
                    chunkListeners.add(items.onPlayerDamage(hit->playerDamage(dimension,hit)));
            }
        }
    }

    private CalciteV1WorldBlocks.World level(String name) {
        if (worldLevels != null) return worldLevels.apply(name);
        if (openedWorld == null || !Set.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end").contains(name))
            return null;
        try {
            var level = openedWorld.level(name);
            var live = openedWorld.liveHooks(name).map(hooks -> hooks.world()).orElse(null);
            return CalciteV1WorldBlocks.World.stock(level, name, live);
        }
        catch (IOException | IllegalArgumentException unavailable) { return null; }
    }

    private void init(long tick) throws IOException {
        if (stopped) throw new IllegalStateException("plugin runtime stopped");
        if (owner == null) owner = Thread.currentThread();
        if (owner != Thread.currentThread()) throw new IllegalStateException("foreign plugin runtime owner");
        if (host != null) return;
        // If startup fails after loading any guest, shutdown still uses that host tick.
        this.tick=tick;
        data = new CalciteV1DataService(dataRoot, new CalciteV1DataService.Owners() {
            @Override public UUID player(long handle) { return identities.get(handle); }
            @Override public String world(long handle) {
                return worlds.entrySet().stream().filter(e -> e.getValue() == handle)
                        .map(Map.Entry::getKey).findFirst().orElse(null);
            }
        });
        var permissions = new CalciteV1PermissionService(handle -> {
            UUID id = identities.get(handle);
            return id == null ? null : new CalciteV1PermissionService.Subject(id, next.operatorLevel(id));
        }, null);
        var commands = new CalciteV1Commands(permissions);
        // Reserve the stock names during input lookup, including owner-added tick commands.
        stockRoots = CalciteV1Commands.roots(StockCommandTree.withTickControls(StockCommandTree.player(4),4));
        if (worldLevels != null || openedWorld != null) {
            for (String name : List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end")) {
                var level = level(name);
                if (level != null) { levels.put(name, level); world(name); }
            }
        }
        var chunkWorlds = new HashMap<Long,String>();
        worlds.forEach((name,raw) -> chunkWorlds.put(raw,name));
        chunkRecords = new CalciteV1StockChunkRecords(chunkWorlds);
        var blocks = worldLevels == null && openedWorld == null ? null : new CalciteV1WorldBlocks(handle -> {
            for (var entry : worlds.entrySet())
                if (entry.getValue() == handle) return levels.get(entry.getKey());
            return null;
        }, () -> new CalciteV1WorldView(worlds.entrySet().stream().map(entry ->
                new CalciteV1WorldView.Entry((int)new CalciteV1.Handle(entry.getValue()).index(),
                        entry.getValue(), entry.getKey())).toList(), Map.of(), null),chunkRecords);
        var services = new CalciteV1EndpointSession.Services(permissions, data,
                new CalciteV1GlobalTaskService(65536), null, commands, blocks, null, null, null,
                openedWorld == null ? null : new CalciteV1WorldPlayerServices(openedWorld,
                        new CalciteV1PlayerMessages(() -> messages, new CalciteV1PlayerControls(() -> playerControls))),language);
        host = new CalciteV1CohortHost(services,payloadSink);
        virtualMenus=new CalciteV1VirtualMenus(online::get,this::deliverVirtualMenuNotice);host.bindVirtualMenus(virtualMenus);
        for (var module : modules) {
            try {
                var result = host.loadTrusted(module.id(), module.granted(), module.features(), module.factory(), tick);
                if (result.status() < 0) System.err.println("plugin " + module.id() + " load failed: " + result.status());
            } catch (IOException | RuntimeException | LinkageError failure) {
                System.err.println("plugin " + module.id() + " rejected: " + failure);
            }
        }
        host.start(tick);
        if(openedWorld!=null&&host.hasStockWorldStateProfile()){
            openedWorld.bindPluginWeatherChoice((name,proposed)->{
                Long handle=worlds.get(name);return handle==null?Optional.of(proposed):host.chooseStockWeather(handle,proposed,this.tick);
            });
            openedWorld.flushPluginWeather();
        }
        if(host.listensForPistons())levels.forEach((name,w)->{
            if(w.live()!=null){
                var region=CalciteV1AdmissionView.Region.forOwner(0,world(name));
                chunkListeners.add(w.live().onPistonMove(plan->host.pistonMove(region,view(Set.of()),plan,this.tick)));
            }
        });
        if(host.observesPistons())levels.forEach((name,w)->{
            if(w.live()!=null){
                var region=CalciteV1AdmissionView.Region.forOwner(0,world(name));
                chunkListeners.add(w.live().onPistonCommitted(receipt->host.pistonCommitted(region,view(Set.of()),receipt,this.tick)));
            }
        });
        if(host.listensForChunks())levels.forEach((name,w) -> {
            long raw=worlds.get(name);
            var region=CalciteV1AdmissionView.Region.forOwner(0,raw);
            chunkListeners.add(w.level().onChunkEvents((pos,generated,snapshot) -> {
                var location=new CalciteV1ChunkView.Location(name,pos);
                try {host.chunkEvent(region,raw,location,generated,chunkRecords,snapshot,this.tick);}
                finally {if(generated==null)chunkRecords.unloaded(location);}
            }));
        });
        configurationStart=host.listensForConfigurationStart();
        configurationChannels=!host.configurationChannelNames().isEmpty();
        playChannels=!host.playChannelNames().isEmpty();
    }

    // This cut is only for the existing trusted Java owner, not guest event registration.
    @Override public boolean wantsStockAutosave(){return next.wantsStockAutosave();}
    @Override public void stockAutosave()throws IOException{next.stockAutosave();}

    @Override public void beforeTick(long tick) throws IOException {
        init(tick);
        this.tick = tick;
        chunkRecords.settle(data);
        reloadMenuBarrier(tick);
        host.beginTick(tick, openedWorld != null && openedWorld.gameTime() >= 0 ? openedWorld.gameTime() : tick);
        if(openedWorld!=null)openedWorld.flushPluginWeather();
        next.beforeTick(tick);
    }

    private long world(String name) {
        return worlds.computeIfAbsent(name, ignored -> CalciteV1.Handle.make(3, worlds.size(), 1).raw());
    }

    private long handle(UUID id) {
        return handles.computeIfAbsent(id, ignored -> {
            if (nextPlayer > 0x7fff_ffffL) throw new IllegalStateException("player handles exhausted");
            long h = CalciteV1.Handle.make(1, nextPlayer++, 1).raw();
            identities.put(h, id);
            return h;
        });
    }

    private long entityHandle(String dimension,int entity) {
        for(var p:online.values())if(p.entity()==entity&&p.dimension().equals(dimension)) {
            var player=new CalciteV1.Handle(handle(p.id()));
            return CalciteV1.Handle.make(2,player.index(),player.generation()).raw();
        }
        // Non-player entity indices occupy a separate part of the handle space.
        return CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(entity),1).raw();
    }

    @Override public boolean allowNaturalSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)
            throws IOException {
        return allowSpawn(dimension,spawn,0)&&next.allowNaturalSpawn(dimension,spawn);
    }

    @Override public boolean allowBreedingSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)
            throws IOException {
        return allowSpawn(dimension,spawn,3)&&next.allowBreedingSpawn(dimension,spawn);
    }

    private boolean allowSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn,int reason) {
        if(host!=null) {
            long entity=CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(spawn.entity()),1).raw();
            int type=calcite.runtime.StatisticRegistry.VANILLA_26_4_1.entityTypeId(spawn.type());
            var pos=spawn.position();
            var snapshot=new calcite.plugin.CalciteV1EntitySnapshot(entity,type,spawn.uuid(),pos.x(),pos.y(),pos.z(),
                    0,0,0,spawn.yaw(),0,spawn.health(),1|64);
            var region=CalciteV1AdmissionView.Region.forOwner(0,world(dimension));
            if(host.entitySpawn(region,view(Set.of()),snapshot,reason,false,tick))return false;
        }
        return true;
    }

    @Override public boolean allowProjectileHit(String dimension,calcite.runtime.LiveItemEntities.ProjectileImpact impact)
            throws IOException {
        if(host!=null) {
            var region=CalciteV1AdmissionView.Region.forOwner(0,world(dimension));
            long projectile=CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(impact.projectile()),1).raw();
            long entity=impact.entity()==null?0:entityHandle(dimension,impact.entity());
            var p=impact.block();
            var block=p==null?null:new calcite.world.BlockPos(p.x(),p.y(),p.z());
            if(host.projectileHit(region,view(Set.of()),projectile,entity,block,false,tick))return false;
        }
        return next.allowProjectileHit(dimension,impact);
    }

    private calcite.runtime.LiveItemEntities.DamageDecision playerDamage(String dimension,calcite.runtime.LiveItemEntities.PlayerDamage hit){
        var baseline=new calcite.runtime.LiveItemEntities.DamageDecision(false,hit.amount(),hit.knockback());
        int kind=switch(hit.damageType()){
            case "minecraft:mob_attack"->mobAttackKind;
            case "minecraft:fireball"->fireballKind;
            default->-1;
        };
        if(kind<0)return baseline;
        var p=online.get(hit.victim());
        if(p==null||p.entity()!=hit.entity()||!p.dimension().equals(dimension))return baseline;
        long by=CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(hit.residentAttacker()),1).raw();
        var attacker=residentLoan(dimension,hit.residentAttacker(),by);
        if(attacker==null||!attacker.snapshot().uuid().equals(hit.attacker()))return baseline;
        var current=new PreparedCohortService.Player(p.id(),p.name(),p.entity(),p.dimension(),hit.motion(),
                hit.level(),hit.food(),hit.saturation(),hit.selected(),hit.health(),p.connection());
        remember(current);
        long victim=CalciteV1AdmissionView.kindOf(handle(current.id()),2);
        var loan=entityLoan(victim);
        if(loan==null)return baseline;
        var region=CalciteV1AdmissionView.Region.forOwner(0,world(dimension));
        long source=CalciteV1.Handle.make(6,Integer.toUnsignedLong(kind),17).raw();
        return host.entityDamage(region,view(Set.of(),loan),loan.snapshot(),source,by,baseline,tick);
    }

    private boolean hasDamageType(){return playerAttackKind>=0||thrownKind>=0||fireballKind>=0;}
    private calcite.runtime.LiveItemEntities.DamageDecision residentDamage(String dimension,calcite.runtime.LiveItemEntities.ResidentDamage hit){
        var baseline=new calcite.runtime.LiveItemEntities.DamageDecision(false,hit.amount(),hit.knockback());
        int kind=switch(hit.damageType()){
            case "minecraft:player_attack"->playerAttackKind;
            case "minecraft:thrown"->thrownKind;
            case "minecraft:fireball"->fireballKind;
            default->-1;
        };
        if(kind<0)return baseline;
        long raw=CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(hit.entity()),1).raw();
        var loan=residentLoan(dimension,hit.entity(),raw);
        if(loan==null||!loan.snapshot().uuid().equals(hit.victim()))return baseline;
        long by;
        if(hit.residentAttacker()>=0){
            by=CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(hit.residentAttacker()),1).raw();
            var shooter=residentLoan(dimension,hit.residentAttacker(),by);
            if(shooter==null||!shooter.snapshot().uuid().equals(hit.attacker()))return baseline;
        }else{
            var attacker=online.get(hit.attacker());
            if(attacker==null||!dimension.equals(attacker.dimension()))return baseline;
            by=CalciteV1AdmissionView.kindOf(handle(attacker.id()),2);
        }
        var region=CalciteV1AdmissionView.Region.forOwner(0,world(dimension));
        long source=CalciteV1.Handle.make(6,Integer.toUnsignedLong(kind),17).raw();
        return host.entityDamage(region,view(Set.of(),loan),loan.snapshot(),source,by,baseline,tick);
    }

    /** The trusted stock-only receipt is forwarded; guest event 70 is not
     * added to the ABI 1.1 event map or dispatch table. */
    @Override public boolean listensForStockItemWear(){return next.listensForStockItemWear();}
    @Override public void stockItemWear(PreparedCohortService.StockItemWear event)throws IOException{next.stockItemWear(event);}
    @Override public boolean listensForStockEquipment(){return next.listensForStockEquipment();}
    @Override public void stockEquipmentCut(PreparedCohortService.StockEquipmentCut cut)throws IOException{next.stockEquipmentCut(cut);}
    @Override public boolean listensForStockEffectRemovals(){return next.listensForStockEffectRemovals();}
    @Override public void stockEffectRemoved(PreparedCohortService.Player player,calcite.game.MobEffects.Kind effect,
            boolean activeAgain)throws IOException{next.stockEffectRemoved(player,effect,activeAgain);}

    @Override public boolean listensForPlayerHeal(){
        return host!=null&&host.listensForEntityHeal()||next.listensForPlayerHeal();
    }

    @Override public calcite.runtime.LiveItemEntities.HealDecision playerHeal(PreparedCohortService.Player player,float amount,String reason)throws IOException{
        if(host!=null&&host.listensForEntityHeal()&&ownsSession(player)){
            var previous=online.get(player.id());
            if(previous.dimension().equals(player.dimension())){
                remember(player);
                long raw=CalciteV1AdmissionView.kindOf(handle(player.id()),2);
                var loan=entityLoan(raw);
                if(loan!=null){
                    var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
                    var decision=host.entityHeal(region,view(Set.of(),loan),loan.snapshot(),reason,amount,tick);
                    if(decision.cancelled())return decision;
                    amount=decision.amount();
                }
            }
        }
        return next.playerHeal(player,amount,reason);
    }

    private calcite.runtime.LiveItemEntities.HealDecision residentHeal(String dimension,calcite.runtime.LiveItemEntities.ResidentHeal heal){
        long raw=CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(heal.entity()),1).raw();
        var loan=residentLoan(dimension,heal.entity(),raw);
        if(loan==null||!loan.snapshot().uuid().equals(heal.uuid()))
            return new calcite.runtime.LiveItemEntities.HealDecision(false,heal.amount());
        var region=CalciteV1AdmissionView.Region.forOwner(0,world(dimension));
        return host.entityHeal(region,view(Set.of(),loan),loan.snapshot(),heal.reason(),heal.amount(),tick);
    }

    private CalciteV1PlayerView view(Set<UUID> departing) {
        return view(departing, null);
    }

    private CalciteV1PlayerView view(Set<UUID> departing, CalciteV1PlayerView.EntityLoan resident) {
        return view(departing,resident,List.copyOf(online.values()));
    }

    private CalciteV1PlayerView view(Set<UUID> departing, CalciteV1PlayerView.EntityLoan resident,
                                     List<PreparedCohortService.Player> present) {
        var players = new ArrayList<CalciteV1PlayerView.Player>();
        for (var p : present) {
            long h = handle(p.id());
            var pos = p.motion().position();
            var facing = p.motion().facing();
            var identity = new CalciteV1PlayerView.Identity(h, p.name(), p.id());
            int mode=switch(p.motion().profile().mode()) {
                case SURVIVAL -> 0; case CREATIVE -> 1; case ADVENTURE -> 2; case SPECTATOR -> 3;
            };
            players.add(new CalciteV1PlayerView.Player(identity, world(p.dimension()), pos.x(), pos.y(), pos.z(),
                    mode, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, 0,
                    facing.yaw(), facing.pitch(), "", departing.contains(p.id()),p.food(),p.saturation(),p.selectedSlot(),p.connection()));
        }
        return new CalciteV1PlayerView(players, List.of(), null, List.of(), null, null,
                raw -> resident != null && resident.snapshot().entity() == raw ? resident : entityLoan(raw),this::entitiesInBox);
    }

    private List<CalciteV1EntitySnapshot> entitiesInBox(long raw,CalciteV1PlayerView.Box box){
        if(openedWorld==null)return null;
        for(var entry:worlds.entrySet())if(entry.getValue()==raw){
            try {
                var owner=openedWorld.liveItems(entry.getKey()).orElse(null);
                if(owner==null)return null;
                var result=new ArrayList<CalciteV1EntitySnapshot>();
                for(var state:owner.pluginEntities(p->box.contains(p.x(),p.y(),p.z())))
                    result.add(residentSnapshot(CalciteV1.Handle.make(2,0x8000_0000L|Integer.toUnsignedLong(state.entity()),1).raw(),state));
                return result;
            }catch(IllegalArgumentException absent){return null;}
            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        return null;
    }

    private static CalciteV1EntitySnapshot residentSnapshot(long raw,calcite.runtime.LiveItemEntities.EntityState state){
        var p=state.position();var v=state.velocity();
        int type=calcite.runtime.StatisticRegistry.VANILLA_26_4_1.entityTypeId(state.type());
        return new CalciteV1EntitySnapshot(raw,type,state.uuid(),p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),
                state.yaw(),state.pitch(),state.health(),state.flags());
    }

    private CalciteV1PlayerView.EntityLoan entityLoan(long raw) {
        var handle=new CalciteV1.Handle(raw);
        if(!handle.isKind(2))return null;
        if(handle.index()<0x8000_0000L) {
            long player=CalciteV1.Handle.make(1,handle.index(),handle.generation()).raw();
            UUID id=identities.get(player);
            var p=id==null?null:online.get(id);
            if(p==null||!Float.isFinite(p.health()))return null;
            var motion=p.motion();var pos=motion.position();var velocity=motion.physics().velocity();var facing=motion.facing();
            int type=calcite.runtime.StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:player");
            var snapshot=new CalciteV1EntitySnapshot(raw,type,id,pos.x(),pos.y(),pos.z(),velocity.x(),velocity.y(),velocity.z(),
                    facing.yaw(),facing.pitch(),p.health(),64|128|(motion.physics().onGround()?1:0));
            return new CalciteV1PlayerView.EntityLoan(0,world(p.dimension()),snapshot,()->
                    currentPlayerNbt(player,id,p.entity(),p.dimension()));
        }
        if(handle.generation()!=1||openedWorld==null)return null;
        int entity=(int)(handle.index()&0x7fff_ffffL);
        for(String dimension:List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end")) {
            var loan = residentLoan(dimension,entity,raw);
            if (loan != null) return loan;
        }
        return null;
    }

    private NbtCodec.CompoundTag currentPlayerNbt(long raw,UUID expected,int entity,String dimension){
        // Revalidate at the read, not when the player directory or event was first made.
        if(playerControls==null||!expected.equals(identities.get(raw)))return null;
        var p=online.get(expected);
        if(p==null||p.entity()!=entity||!p.dimension().equals(dimension))return null;
        try{return playerControls.playerNbt(expected,entity,dimension).orElse(null);}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    private calcite.wire.NbtCodec.CompoundTag currentResidentNbt(String dimension,int id,UUID expected){
        if(openedWorld==null)return null;
        try {
            var current=openedWorld.liveItems(dimension).orElse(null);
            return current==null?null:current.pluginEntityNbt(id,expected);
        } catch(IllegalArgumentException absent){return null;}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    private CalciteV1PlayerView.EntityLoan residentLoan(String dimension,int entity,long raw) {
        if (openedWorld == null) return null;
        try {
            var items=openedWorld.liveItems(dimension).orElse(null);
            var state=items==null?null:items.entityState(entity).orElse(null);
            if(state==null)return null;
            var snapshot=residentSnapshot(raw,state);
            return new CalciteV1PlayerView.EntityLoan(0,world(dimension),snapshot,()->
                    currentResidentNbt(dimension,entity,state.uuid()));
        }catch(IllegalArgumentException absent){return null;}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    private static boolean sameSession(PreparedCohortService.Player previous,PreparedCohortService.Player current) {
        return previous!=null&&current!=null&&previous.id().equals(current.id())&&previous.entity()==current.entity();
    }

    private boolean ownsSession(PreparedCohortService.Player player) {
        return sameSession(online.get(player.id()),player);
    }

    private void presence(PreparedCohortService.Player p, boolean quit) {
        var region = CalciteV1AdmissionView.Region.forOwner(0, world(p.dimension()));
        var event = quit ? CalciteV1JoinQuit.Event.QUIT : CalciteV1JoinQuit.Event.JOIN;
        host.joinQuit(region, view(quit ? Set.of(p.id()) : Set.of()), handle(p.id()), event, null, tick);
    }

    @Override public boolean continuePlaying(long tick, List<PreparedCohortService.Player> players) throws IOException {
        init(tick);
        var current = new LinkedHashMap<UUID, PreparedCohortService.Player>();
        for (var p : players)
            if(current.putIfAbsent(p.id(),p)!=null)throw new IllegalArgumentException("repeated player in owner snapshot");
        for (var old : List.copyOf(online.values())) {
            if(sameSession(old,current.get(old.id())))continue;
            // A reconnect may replace an entity before there is an empty owner tick.
            try{if(virtualMenus!=null)virtualMenus.departing(old);presence(old,true);}
            finally{
                online.remove(old.id());
                Long h=handles.remove(old.id());
                if(h!=null)identities.remove(h);
                data.forgetPlayer(old.id());
            }
        }
        for (var p : current.values()) {
            boolean joined = remember(p) == null;
            if (joined) presence(p, false);
        }
        if(host.hasRegionalMessages())host.regionalMessages(view(Set.of()),tick);
        if(openedWorld!=null){
            openedWorld.flushPluginWeather();
            var stateBatch=new ArrayList<CalciteV1CohortHost.StockNotice>();
            for(var notice:openedWorld.drainGuestStockStateNotices()){
                var f=notice.fields();
                var row=new LinkedHashMap<String,calcite.wire.NbtCodec.Tag>();
                row.put("cause",new calcite.wire.NbtCodec.IntTag(java.nio.ByteBuffer.wrap(f.get("cause")).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt()));
                int event;
                if(notice.name().equals("world_state_change")){
                    var name=new String(f.get("world"),java.nio.charset.StandardCharsets.UTF_8);
                    Long worldHandle=worlds.get(name);if(worldHandle==null)continue;
                    row.put("world",new calcite.wire.NbtCodec.LongTag(worldHandle));
                    row.put("what",new calcite.wire.NbtCodec.IntTag(java.nio.ByteBuffer.wrap(f.get("what")).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt()));
                    for(String key:List.of("before","after"))
                        row.put(key,new calcite.wire.NbtCodec.LongTag(java.nio.ByteBuffer.wrap(f.get(key)).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong()));
                    event=80;
                }else if(notice.name().equals("game_rule_change")){
                    for(String key:List.of("rule","before","after"))
                        row.put(key,new calcite.wire.NbtCodec.StringTag(new String(f.get(key),java.nio.charset.StandardCharsets.UTF_8)));
                    event=81;
                }else continue;
                stateBatch.add(new CalciteV1CohortHost.StockNotice(event,row));
            }
            host.stockStateNotices(stateBatch,tick);
            openedWorld.guestStockStateNotices(host.listensStockStateNotices());
        }
        host.endTick(tick, openedWorld != null && openedWorld.gameTime() >= 0 ? openedWorld.gameTime() : tick);
        if(openedWorld!=null)openedWorld.flushPluginWeather();
        return next.continuePlaying(tick, players);
    }

    @Override public boolean offersLocalStockMenus(){return virtualMenus!=null&&virtualMenus.hasOffers()||next.offersLocalStockMenus();}
    @Override public Optional<calcite.runtime.LocalStockMenu> localStockMenu(long tick,PreparedCohortService.Player player){
        if(virtualMenus!=null){var offer=virtualMenus.offer(player);if(offer.isPresent())return offer;}
        return next.localStockMenu(tick,player);
    }
    private PreparedCohortService.Player remember(PreparedCohortService.Player p){
        var prior=online.get(p.id());
        if(p.selectorEntered()==0&&sameSession(prior,p)&&prior.selectorEntered()>0)
            p=p.withSelectorOrder(prior.selectorJoined(),prior.selectorEntered());
        return online.put(p.id(),p);
    }
    private void deliverVirtualMenuNotice(CalciteV1VirtualMenus.Notice notice){
        if(host==null)return;var p=notice.player();var live=online.get(p.id());
        long subject=notice.event().playerPresent()&&sameSession(p,live)&&p.selectorEntered()==live.selectorEntered()&&p.dimension().equals(live.dimension())?handle(p.id()):0;
        if(subject==0&&notice.event().phase()==calcite.runtime.LocalStockMenu.Phase.CLICK)return;
        // Native virtual_menu_gone has no player loan. Excluding this exact stale
        // participant from the callback directory also prevents re-resolving them by name/UUID.
        var directory=subject==0&&notice.event().phase()==calcite.runtime.LocalStockMenu.Phase.CLOSED?
                view(Set.of(),null,online.values().stream().filter(other->!sameSession(p,other)).toList()):view(Set.of());
        host.virtualMenuNotice(notice,CalciteV1AdmissionView.Region.forOwner(0,world(p.dimension())),directory,subject,tick);
    }

    @Override public void interacted(PreparedCohortService.Interaction interaction) throws IOException {
        if (host != null && interaction.request().kind() == calcite.wire.PlayPeerInteraction.Kind.INTERACT) {
            var source = interaction.source();
            var target = interaction.target();
            if (ownsSession(source)&&ownsSession(target)&&source.dimension().equals(target.dimension())) {
                remember(source);
                remember(target);
                var region = CalciteV1AdmissionView.Region.forOwner(0, world(source.dimension()));
                if (host.interactEntity(region, view(Set.of()), handle(source.id()), handle(target.id()),
                        interaction.request().hand(), tick)) return;
            }
        }
        next.interacted(interaction);
    }

    @Override public boolean allowResidentInteraction(PreparedCohortService.ResidentInteraction interaction) throws IOException {
        var source = interaction.source();
        var request = interaction.request();
        if (host != null && host.listensForInteraction() && request.kind() == calcite.wire.PlayPeerInteraction.Kind.INTERACT
                && ownsSession(source)) {
            remember(source);
            long raw = entityHandle(source.dimension(), request.entity());
            var loan = residentLoan(source.dimension(), request.entity(), raw);
            if (loan == null || !loan.snapshot().uuid().equals(interaction.target())
                    || new CalciteV1.Handle(raw).index() < 0x8000_0000L) return false;
            var region = CalciteV1AdmissionView.Region.forOwner(0, world(source.dimension()));
            if (host.interactEntity(region, view(Set.of(), loan), handle(source.id()), raw, request.hand(), tick))
                return false;
        }
        return next.allowResidentInteraction(interaction);
    }

    @Override public boolean allowInteraction(PreparedCohortService.Interaction interaction) throws IOException {
        if (host != null && interaction.request().kind() == calcite.wire.PlayPeerInteraction.Kind.INTERACT) {
            var source = interaction.source();
            var target = interaction.target();
            if (ownsSession(source)&&ownsSession(target)&&source.dimension().equals(target.dimension())) {
                remember(source);
                remember(target);
                var region = CalciteV1AdmissionView.Region.forOwner(0, world(source.dimension()));
                if (host.interactEntity(region, view(Set.of()), handle(source.id()), handle(target.id()),
                        interaction.request().hand(), tick)) return false;
            }
        }
        return next.allowInteraction(interaction);
    }

    @Override public boolean listensForStockBlockPlaced(){return next.listensForStockBlockPlaced();}
    @Override public void stockBlockPlaced(PreparedCohortService.StockBlockPlaced event)throws IOException{next.stockBlockPlaced(event);}
    @Override public PreparedCohortService.PlacementDecision blockPlacement(PreparedCohortService.BlockPlacement event)
            throws IOException {
        if(host==null||!ownsSession(event.player()))return next.blockPlacement(event);
        var player=event.player();remember(player);
        var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
        var pos=event.pos();var against=event.against();
        var decision=host.blockPlacement(region,view(Set.of()),handle(player.id()),
                new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()),
                new calcite.world.BlockPos(against.x(),against.y(),against.z()),
                event.state(),event.cancelled(),tick);
        return next.blockPlacement(new PreparedCohortService.BlockPlacement(player,event.pos(),event.against(),
                decision.state(),decision.cancelled()));
    }
    @Override public boolean listensForStockMenuDrop(){return host!=null&&host.listensForStockMenuDrop()||next.listensForStockMenuDrop();}
    @Override public PreparedCohortService.StockMenuDropDecision stockMenuDrop(PreparedCohortService.StockMenuDrop event)throws IOException{
        var item=event.stack();boolean cancelled=event.cancelled();
        if(host!=null&&host.listensForStockMenuDrop()){
            if(!ownsSession(event.player()))return new PreparedCohortService.StockMenuDropDecision(item,true);
            var player=event.player();remember(player);var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
            var decision=host.stockMenuDrop(region,view(Set.of()),handle(player.id()),new CalciteV1ItemDrop.Decision(item,cancelled),tick);
            item=decision.stack();cancelled=decision.cancelled();
        }
        return next.stockMenuDrop(new PreparedCohortService.StockMenuDrop(event.player(),item,cancelled));
    }

    @Override public boolean listensForStockCrafted(){return next.listensForStockCrafted();}
    @Override public void stockCrafted(PreparedCohortService.StockCrafted event)throws IOException{next.stockCrafted(event);}
    @Override public boolean listensForInventoryClick(){
        return host!=null&&host.listensForInventoryClick()||next.listensForInventoryClick();
    }
    @Override public boolean inventoryClick(PreparedCohortService.InventoryClick event)throws IOException{
        boolean cancelled=event.cancelled();
        if(host!=null&&host.listensForInventoryClick()&&ownsSession(event.player())){
            var player=event.player();remember(player);
            CalciteV1InventoryClick.Input input=null;
            try{
                var slots=new ArrayList<Optional<CalciteV1InventoryClick.Stack>>(event.visible().size());
                for(var s:event.visible())slots.add(clickStack(s));
                var h=event.header();
                input=new CalciteV1InventoryClick.Input(h.slot(),h.button(),
                        CalciteV1InventoryClick.Action.values()[h.input().ordinal()],clickStack(event.carried()),slots);
            }catch(IllegalArgumentException|IOException unsupported){
                // A registered veto must not be bypassed because a slot exceeds the current
                // snapshot codec envelope. Keep the stock unchanged and repair the view.
                return true;
            }
            if(input!=null){
                var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
                cancelled=host.cancelInventoryClick(region,view(Set.of()),handle(player.id()),input,cancelled,tick);
            }
        }
        return next.inventoryClick(new PreparedCohortService.InventoryClick(event.player(),event.header(),
                event.visible(),event.carried(),cancelled));
    }
    private static Optional<CalciteV1InventoryClick.Stack> clickStack(calcite.wire.ScalarItemStacks.Stack s)throws IOException{
        if(s==null)return Optional.empty();
        var saved=calcite.world.StockItemData.toSavedPlay(s);
        if(saved==null)throw new IOException("unrepresentable inventory stack");
        return Optional.of(new CalciteV1InventoryClick.Stack(NbtCodec.writeNetwork(saved)));
    }
    @Override public PreparedCohortService.BreakDecision blockBreak(PreparedCohortService.BlockBreak event)throws IOException {
        if(host==null||!ownsSession(event.player()))return next.blockBreak(event);
        var player=event.player();remember(player);
        var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
        var pos=event.pos();
        var drops=new ArrayList<NbtCodec.CompoundTag>();
        if(!event.clearDrops())for(var stack:event.drops()) {
            var saved=calcite.world.StockItemData.toSavedPlay(stack);
            if(saved==null)throw new IOException("empty block loot stack");
            drops.add(saved);
        }
        var decision=host.blockBreak(region,view(Set.of()),handle(player.id()),
                new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()),event.state(),drops,event.cancelled(),tick);
        return next.blockBreak(new PreparedCohortService.BlockBreak(player,pos,event.state(),event.drops(),
                decision.cancelled(),event.clearDrops()||decision.clearDrops()));
    }

    @Override public boolean allowPlayer(UUID id) { return next.allowPlayer(id); }
    @Override public int operatorLevel(UUID id) { return next.operatorLevel(id); }
    @Override public List<PreparedCohortService.Transfer> transfers(long tick,
            List<PreparedCohortService.Player> players) throws IOException { return next.transfers(tick, players); }
    @Override public void transferred(PreparedCohortService.TransferResult result) throws IOException { next.transferred(result); }

    // No ABI 1.6 guest event advertised by this ABI 1.1 runtime.
    @Override public boolean listensForDirectItemUse(){return next.listensForDirectItemUse();}
    @Override public PreparedCohortService.DirectUseDecision directItemUse(
            PreparedCohortService.DirectItemUse event,PreparedCohortService.DirectUseDecision previous)throws IOException{
        return next.directItemUse(event,previous);
    }
    @Override public boolean allowConsumption(PreparedCohortService.Player player,calcite.wire.ScalarItemStacks.Stack item)
            throws IOException {
        if(host!=null&&host.listensForConsumption()&&ownsSession(player)){
            var saved=calcite.world.StockItemData.toSavedPlay(item);
            if(saved!=null){
                remember(player);
                var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
                if(host.cancelConsumption(region,view(Set.of()),handle(player.id()),saved,tick))return false;
            }
        }
        return next.allowConsumption(player,item);
    }

    @Override public boolean hasPlayChannels(){return playChannels||next.hasPlayChannels();}
    @Override public List<String> playChannelNames(){return mergedChannelNames(host.playChannelNames(),next.playChannelNames());}
    @Override public void playPayload(CalciteV1AdmissionView.Net connection,String channel,byte[] bytes)throws IOException{
        if(host==null||!host.customPayload(connection,channel,bytes,tick))next.playPayload(connection,channel,bytes);
    }
    @Override public boolean hasConfigurationChannels(){return configurationChannels||next.hasConfigurationChannels();}
    @Override public List<String> configurationChannelNames(){
        return mergedChannelNames(host.configurationChannelNames(),next.configurationChannelNames());
    }
    private static List<String> mergedChannelNames(List<String> own,List<String> rest){
        if(rest.isEmpty())return own;
        if(own.isEmpty())return rest;
        var names=new LinkedHashSet<>(own);
        for(var name:rest)if(!names.add(name))throw new IllegalStateException("duplicate custom channel: "+name);
        return List.copyOf(names);
    }
    @Override public void configurationPayload(CalciteV1AdmissionView.Net connection,String channel,byte[] bytes)throws IOException{
        if(host==null||!host.customPayload(connection,channel,bytes,tick))next.configurationPayload(connection,channel,bytes);
    }
    @Override public boolean listensForConfigurationStart(){return configurationStart||next.listensForConfigurationStart();}
    @Override public void configurationStarted(CalciteV1AdmissionView.Net connection,calcite.wire.LoginPackets.Profile profile)throws IOException{
        if(host!=null && configurationStart)host.configurationStarted(connection,profile,tick);
        next.configurationStarted(connection,profile);
    }

    @Override public void configurationResourcePackStatus(long connection,
            calcite.wire.ConfigurationPackets.ResourcePackReply reply) throws IOException {
        configurationResourcePackStatus(new CalciteV1AdmissionView.Net(connection, 3), reply);
    }

    @Override public void configurationResourcePackStatus(CalciteV1AdmissionView.Net connection,
            calcite.wire.ConfigurationPackets.ResourcePackReply reply) throws IOException {
        if (host != null) host.resourcePackStatus(connection, reply, tick);
        next.configurationResourcePackStatus(connection, reply);
    }

    @Override public void resourcePackStatus(PreparedCohortService.Player player,
            calcite.wire.ConfigurationPackets.ResourcePackReply reply) throws IOException {
        if (host != null && ownsSession(player)) {
            remember(player);
            var region = CalciteV1AdmissionView.Region.forOwner(0, world(player.dimension()));
            host.resourcePackStatus(region, view(Set.of()), handle(player.id()), reply, tick);
        }
        next.resourcePackStatus(player, reply);
    }

    @Override public boolean listensForMovement(boolean block) {
        return host != null && host.listensForMovement(block) || next.listensForMovement(block);
    }

    @Override public calcite.game.AuthoritativeMovement.Cancel cancelMovement(PreparedCohortService.Player player,
            calcite.game.AuthoritativeMovement.Proposed move) throws IOException {
        if (host != null && ownsSession(player)) {
            remember(player);
            var region = CalciteV1AdmissionView.Region.forOwner(0, world(player.dimension()));
            var decision = host.cancelMovement(region, view(Set.of()), handle(player.id()), move, tick);
            if (decision != calcite.game.AuthoritativeMovement.Cancel.NONE) return decision;
        }
        return next.cancelMovement(player, move);
    }

    @Override public boolean allowHeldSelection(PreparedCohortService.Player player,int previous,int requested)
            throws IOException {
        if(host!=null&&host.listensForHeldSelection()&&ownsSession(player)){
            remember(player);
            var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
            if(host.cancelHeldSelection(region,view(Set.of()),handle(player.id()),previous,requested,tick))return false;
        }
        return next.allowHeldSelection(player,previous,requested);
    }

    @Override public Optional<calcite.runtime.PlaySignedChatAudience.Moderation> moderateChat(
            PreparedCohortService.Player sender,calcite.wire.AuthenticatedPlayChat.MessageAccepted message,
            List<PreparedCohortService.Player> players)throws IOException {
        var downstream=next.moderateChat(message);
        if(downstream.isEmpty()||host==null||!host.listensForChat())return downstream;
        var rule=downstream.orElseThrow();
        var excluded=new LinkedHashSet<Long>();
        for(var id:rule.excluded())if(players.stream().anyMatch(p->p.id().equals(id)))excluded.add(handle(id));
        var directory=view(Set.of(),null,players);
        var region=CalciteV1AdmissionView.Region.forOwner(0,world(sender.dimension()));
        var initial=new CalciteV1Chat.Decision(false,rule.filter(),rule.forceFilter(),excluded);
        var result=host.chat(region,directory,handle(sender.id()),message.content(),initial,tick);
        if(result.cancelled())return Optional.empty();
        var ids=new LinkedHashSet<UUID>();
        for(long h:result.excluded()){
            UUID id=identities.get(h);
            if(id!=null&&players.stream().anyMatch(p->p.id().equals(id)))ids.add(id);
        }
        return Optional.of(new calcite.runtime.PlaySignedChatAudience.Moderation(result.filter(),result.forceFilter(),ids));
    }

    @Override public void changedWorld(PreparedCohortService.Player player,String from)throws IOException {
        if(host!=null&&ownsSession(player)&&!from.equals(player.dimension())){
            remember(player);
            var previous=worlds.get(from);var destination=worlds.get(player.dimension());
            if(previous!=null&&destination!=null&&host.listensForWorldChange()){
                var region=CalciteV1AdmissionView.Region.forOwner(0,destination);
                host.changedWorld(region,view(Set.of()),handle(player.id()),previous,destination,tick);
            }
        }
        next.changedWorld(player,from);
    }
    @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
            calcite.wire.PlayCommandSuggestions.Request request)throws IOException {
        return suggestions(player,request,()->List.of(player));
    }
    @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
            calcite.wire.PlayCommandSuggestions.Request request,
            java.util.function.Supplier<List<PreparedCohortService.Player>> roster)throws IOException {
        if(host!=null&&ownsSession(player)){
            remember(player);
            var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
            var answer=host.suggestions(request,CalciteV1Commands.Source.player(handle(player.id())),stockRoots,region,view(Set.of()),tick);
            if(answer.isPresent())return answer.orElseThrow();
        }
        return next.suggestions(player,request,roster);
    }
    @Override public Optional<String> preprocessCommand(PreparedCohortService.Player player,String command)throws IOException{
        if(host!=null&&host.listensForCommandPreprocess()){
            // A command just before the plugin's first owner snapshot must not bypass
            // a registered veto, or borrow an old reconnect generation.
            if(!ownsSession(player))return Optional.empty();
            remember(player);
            var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
            var edited=host.preprocessPlayerCommand(command,handle(player.id()),stockRoots,region,view(Set.of()),tick);
            if(edited.isEmpty())return Optional.empty();
            command=edited.orElseThrow();
        }
        return next.preprocessCommand(player,command);
    }

    @Override public Optional<List<byte[]>> command(PreparedCohortService.Player player, String command) throws IOException {
        return command(player,command,List.of());
    }
    @Override public Optional<List<byte[]>> command(PreparedCohortService.Player player, String command,
            List<PreparedCohortService.Player> players) throws IOException {
        return command(player,command,players,(targets,item,count)->false);
    }
    @Override public Optional<List<byte[]>> command(PreparedCohortService.Player player, String command,
            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access) throws IOException {
        if (host != null && ownsSession(player)) {
            remember(player);
            long h=handle(player.id());
            var region=CalciteV1AdmissionView.Region.forOwner(0,world(player.dimension()));
            var delivery = host.command(command, CalciteV1Commands.Source.player(h), stockRoots, region, view(Set.of()), tick);
            if (delivery.isPresent()) {
                var packets = new ArrayList<byte[]>();
                for (var reply : delivery.orElseThrow().replies()) {
                    var tag = NbtCodec.readNetwork(reply.text());
                    if (reply.failure()) {
                        if (tag instanceof NbtCodec.StringTag s)
                            tag = new NbtCodec.CompoundTag(Map.of("text", s, "color", new NbtCodec.StringTag("red")));
                        else if (tag instanceof NbtCodec.ListTag l)
                            tag = new NbtCodec.CompoundTag(Map.of("text", new NbtCodec.StringTag(""),
                                    "color", new NbtCodec.StringTag("red"), "extra", l));
                        else
                            tag = new NbtCodec.CompoundTag(Map.of("text", new NbtCodec.StringTag(""),
                                    "color", new NbtCodec.StringTag("red"),
                                    "extra", new NbtCodec.ListTag(tag.type(), List.of(tag))));
                    }
                    packets.add(new PlayChatPresentation.SystemMessage(tag, false).encode());
                }
                return Optional.of(List.copyOf(packets));
            }
        }
        return next.command(player, command, players,access);
    }

    /** Merge plugin commands after the owner has projected the player's stock commands. */
    @Override public CommandTreePacket.Tree commandTree(PreparedCohortService.Player player, CommandTreePacket.Tree stock) {
        var projected=next.commandTree(player,stock);
        if(host==null)return projected;
        return host.commandTree(projected,CalciteV1Commands.Source.player(handle(player.id())),stockRoots);
    }

    @Override public List<byte[]> scoreboardJoinState()throws IOException{return next.scoreboardJoinState();}
    @Override public int locatorTeamColor(String profile){return next.locatorTeamColor(profile);}
    @Override public calcite.runtime.StockSignedMessageCommands.Names shutdownNames(List<PreparedCohortService.Player> players) {
        return next.shutdownNames(players);
    }

    @Override public void stopped() throws IOException {
        if (stopped) return;
        if(owner!=null&&owner!=Thread.currentThread())
            throw new IllegalStateException("foreign plugin runtime owner");
        synchronized(this){reloadQueueClosed=true;pendingMenuReloads.clear();}
        stopped=true;
        try {
            // Server stop unloads plugins before the cohort removes its remaining peers.
            // Ordinary departures have already been delivered by continuePlaying.
            if(host!=null){if(virtualMenus!=null){virtualMenus.retire();}host.stop(tick);}
        } finally {
            chunkListeners.forEach(Runnable::run);chunkListeners.clear();
            host=null;
            if (chunkRecords != null) chunkRecords.close();
            openedWorld=null;
            messages=null;
            playerControls=null;
            playerAttackKind=thrownKind=fireballKind=mobAttackKind=-1;
            online.clear();
            identities.clear();
            handles.clear();
            levels.clear();
            worlds.clear();
            try { if(data!=null)data.close(); }
            finally { next.stopped(); }
        }
    }
}
