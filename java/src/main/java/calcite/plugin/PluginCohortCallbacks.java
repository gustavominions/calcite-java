package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.PlayPeerInteraction;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Adapts paired cohort interactions to the trusted Java plugin SPI. A cancelled event suppresses
 * the downstream interaction callback. The cohort currently provides notification after pairing;
 * it does not use this decision to undo gameplay or network effects.
 */
public final class PluginCohortCallbacks implements PreparedCohortService.AfterTick {
    private final PluginHost plugins;
    private final PreparedCohortService.AfterTick next;
    private final PluginPlayerPresence presence;
    private PreparedCohortService.TicketedWorld noticeWorld;
    private TrustedChunkSessionExpiry chunkSessions;
    private boolean levelsHeard;
    private record LevelSession(UUID player,int entity,long connection){}
    private Map<LevelSession,Integer> toldLevels=Map.of();
    private final TrustedStockEquipment equipmentNotices=new TrustedStockEquipment();
    private static final PreparedCohortService.StockEquipmentCut EMPTY_EQUIPMENT=new PreparedCohortService.StockEquipmentCut(List.of(),List.of());
    private PreparedCohortService.StockEquipmentCut pendingEquipment=EMPTY_EQUIPMENT;


    public PluginCohortCallbacks(PluginHost plugins, PreparedCohortService.AfterTick next) {
        this.plugins = Objects.requireNonNull(plugins);
        this.next = Objects.requireNonNull(next);
        this.presence = new PluginPlayerPresence(plugins);
    }

    @Override public void bindPluginPayloads(CalciteV1ConnectionPosts.Sink sink){next.bindPluginPayloads(sink);}
    @Override public void worldOpened(PreparedCohortService.TicketedWorld world) throws IOException {
        noticeWorld=world;
        if(chunkSessions!=null)throw new IllegalStateException("trusted chunk session owner already bound");
        if(plugins.plugins().stream().anyMatch(p->p.capabilities().contains("persistence"))){
            var levels=world.trustedChunkSessionLevels();
            if(!levels.isEmpty())chunkSessions=new TrustedChunkSessionExpiry(levels);
        }
        plugins.bindStockWorldState(world);
        world.stockStateNotices(plugins.listens("world_state_change")||plugins.listens("game_rule_change"));
        next.worldOpened(world);
    }

    @Override public calcite.wire.LoginConfigurationSession.Configuration networkConfiguration(
            calcite.wire.LoginConfigurationSession.Configuration config) throws IOException {
        return next.networkConfiguration(config);
    }

    @Override public void beforeTick(long tick) throws IOException {
        if(chunkSessions!=null)chunkSessions.settle(plugins);
        plugins.startTick(tick);
        next.beforeTick(tick);
    }

    @Override public Optional<calcite.runtime.PlaySignedChatAudience.Moderation> moderateChat(
            calcite.wire.AuthenticatedPlayChat.MessageAccepted message) throws IOException {
        return next.moderateChat(message);
    }

    @Override public Optional<calcite.runtime.ReplayInputTape> inputTape() { return next.inputTape(); }

    @Override public boolean wantsStockAutosave(){return !plugins.plugins().isEmpty()||next.wantsStockAutosave();}
    @Override public void stockAutosave()throws IOException {
        if(noticeWorld!=null){
            // Native data_event runs in the current turn, without beginning
            // another plugin tick. Its committed records join this save cut.
            if(plugins.listens("autosave"))plugins.dispatch(new PluginEvent("autosave",PluginEvent.Scope.GLOBAL,
                    false,Map.of(),Set.of()));
            try{plugins.flush();}
            catch(IOException failure){System.err.println("Plugin data checkpoint failed: "+failure.getMessage());}
        }
        next.stockAutosave();
    }

    @Override public boolean offersLocalStockMenus(){return next.offersLocalStockMenus();}
    @Override public Optional<calcite.runtime.LocalStockMenu> localStockMenu(long tick,PreparedCohortService.Player player){
        return next.localStockMenu(tick,player);
    }
    @Override public boolean allowPlayer(UUID id) { return next.allowPlayer(id); }

    @Override public boolean listensForStockItemWear(){return plugins.listens("player_item_wear")||next.listensForStockItemWear();}
    @Override public void stockItemWear(PreparedCohortService.StockItemWear event)throws IOException{
        var player=event.player();var connection=player.connection();
        if(noticeWorld!=null&&connection!=null&&connection.peer()!=null&&connection.state()!=null&&connection.state().live()
                &&connection.protocolState()==CalciteV1AdmissionView.PLAY&&player.selectorJoined()>0&&plugins.listens("player_item_wear")){
            // The saved stock codec and bounded SPI frame stay authoritative;
            // the read-only receipt cannot veto an already committed wear.
            try{
                var changes=new java.util.ArrayList<calcite.wire.NbtCodec.Tag>();
                for(var row:event.changes()){
                    var item=calcite.world.StockItemData.toSavedPlay(row.item());
                    if(item==null)break;
                    var fields=new java.util.HashMap<String,calcite.wire.NbtCodec.Tag>();
                    fields.put("slot",new calcite.wire.NbtCodec.IntTag(row.slot()));fields.put("item",item);
                    fields.put("max",new calcite.wire.NbtCodec.IntTag(row.max()));fields.put("left",new calcite.wire.NbtCodec.IntTag(row.left()));
                    changes.add(new calcite.wire.NbtCodec.CompoundTag(fields));
                }
                if(!changes.isEmpty()&&changes.size()==event.changes().size()){
                    byte[] encoded=calcite.wire.NbtCodec.writeNetwork(new calcite.wire.NbtCodec.ListTag(10,changes));
                    if(encoded.length+16L<=PluginEvent.MAX_EVENT_BYTES)
                        plugins.dispatch(new PluginEvent("player_item_wear",PluginEvent.Scope.REGION,false,
                                Map.of("player",uuid(player.id()),"changes",encoded),Set.of()));
                }
            }catch(IOException unsupported){/* no widened stock codec or frame */}
        }
        next.stockItemWear(event);
    }
    @Override public boolean listensForStockEquipment(){return equipmentNotices.retaining()||plugins.listens("player_equipment_changed")||next.listensForStockEquipment();}
    @Override public void stockEquipmentCut(PreparedCohortService.StockEquipmentCut cut)throws IOException{
        pendingEquipment=cut;
        next.stockEquipmentCut(cut);
    }

    @Override public boolean listensForStockEffectRemovals(){
        return plugins.listens("player_effect_removed")||next.listensForStockEffectRemovals();
    }
    @Override public void stockEffectRemoved(PreparedCohortService.Player player,calcite.game.MobEffects.Kind effect,
            boolean activeAgain)throws IOException{
        var connection=player.connection();
        if(noticeWorld!=null&&connection!=null&&connection.peer()!=null&&connection.state()!=null&&connection.state().live()
                &&connection.protocolState()==CalciteV1AdmissionView.PLAY&&player.selectorJoined()>0&&
                plugins.listens("player_effect_removed"))
            plugins.dispatch(new PluginEvent("player_effect_removed",PluginEvent.Scope.REGION,false,
                    Map.of("player",uuid(player.id()),"effect",integer(effect.id()),
                            "active_again",new byte[]{(byte)(activeAgain?1:0)}),Set.of()));
        next.stockEffectRemoved(player,effect,activeAgain);
    }

    @Override public boolean listensForDirectItemUse(){
        return plugins.listens("player_use_item")||next.listensForDirectItemUse();
    }

    @Override public PreparedCohortService.DirectUseDecision directItemUse(
            PreparedCohortService.DirectItemUse event,PreparedCohortService.DirectUseDecision previous)throws IOException {
        if(!plugins.listens("player_use_item"))return next.directItemUse(event,previous);
        var saved=calcite.world.StockItemData.toSavedPlay(event.item());
        if(saved==null)return next.directItemUse(event,previous);
        var result=plugins.dispatch(new PluginEvent("player_use_item",PluginEvent.Scope.REGION,true,previous.cancelled(),
                Map.of("player",uuid(event.player().id()),"hand",integer(event.hand()==calcite.game.PlayerBlockUse.Hand.MAIN?0:1),
                        "item",calcite.wire.NbtCodec.writeNetwork(saved),"sneaking",new byte[]{(byte)(event.sneaking()?1:0)},
                        "handled",new byte[]{(byte)(previous.handled()?1:0)},"cooldown_ticks",integer(previous.cooldownTicks())),
                Set.of("handled","cooldown_ticks")));
        var fields=result.fields();
        byte[] handled=fields.get("handled"),cooldown=fields.get("cooldown_ticks");
        return next.directItemUse(event,new PreparedCohortService.DirectUseDecision(result.cancelled(),
                handled.length==1&&handled[0]==1,cooldown.length==4?ByteBuffer.wrap(cooldown)
                .order(ByteOrder.LITTLE_ENDIAN).getInt():0));
    }

    @Override public boolean allowConsumption(PreparedCohortService.Player player,calcite.wire.ScalarItemStacks.Stack item)
            throws IOException {
        var saved = calcite.world.StockItemData.toSavedPlay(item);
        if (saved != null && plugins.listens("item_consumed")) {
            byte[] wire = calcite.wire.NbtCodec.writeNetwork(saved);
            if (cancel("item_consumed", Map.of("player", uuid(player.id()), "item", wire))) return false;
        }
        return next.allowConsumption(player,item);
    }

    @Override public boolean allowHeldSelection(PreparedCohortService.Player player,int oldSlot,int requested)throws IOException {
        if (cancel("player_slot_change", Map.of("player", uuid(player.id()),
                "old_slot", integer(oldSlot), "new_slot", integer(requested)))) return false;
        return next.allowHeldSelection(player,oldSlot,requested);
    }

    @Override public boolean listensForMovement(boolean block) {
        return plugins.listens(block ? "player_move_block" : "player_move") || next.listensForMovement(block);
    }

    @Override public boolean hasPlayChannels(){return next.hasPlayChannels();}
    @Override public List<String> playChannelNames(){return next.playChannelNames();}
    @Override public void playPayload(CalciteV1AdmissionView.Net connection,String channel,byte[] bytes)throws IOException{
        next.playPayload(connection,channel,bytes);
    }
    @Override public boolean hasConfigurationChannels(){return next.hasConfigurationChannels();}
    @Override public List<String> configurationChannelNames(){return next.configurationChannelNames();}
    @Override public void configurationPayload(CalciteV1AdmissionView.Net connection,String channel,byte[] bytes)throws IOException{
        next.configurationPayload(connection,channel,bytes);
    }
    @Override public boolean listensForConfigurationStart(){return next.listensForConfigurationStart();}
    @Override public void configurationStarted(CalciteV1AdmissionView.Net connection,calcite.wire.LoginPackets.Profile profile)throws IOException{
        next.configurationStarted(connection,profile);
    }

    @Override public void resourcePackStatus(PreparedCohortService.Player player,
            calcite.wire.ConfigurationPackets.ResourcePackReply reply) throws IOException {
        if (plugins.listens("resource_pack_status"))
            plugins.dispatch(new PluginEvent("resource_pack_status", PluginEvent.Scope.REGION, false,
                    Map.of("player", uuid(player.id()), "pack", reply.id().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            "action", integer(reply.action().ordinal())), Set.of()));
        next.resourcePackStatus(player, reply);
    }

    @Override public AuthoritativeMovement.Cancel cancelMovement(PreparedCohortService.Player player,
            AuthoritativeMovement.Proposed move) throws IOException {
        var from = move.original().position();
        var to = move.destination();
        if (plugins.listens("player_move") && cancel("player_move", Map.of(
                "player", uuid(player.id()), "from", vector(from.x(), from.y(), from.z()),
                "to", vector(to.x(), to.y(), to.z())))) return AuthoritativeMovement.Cancel.MOVE;
        if (move.crossesBlock() && plugins.listens("player_move_block") && cancel("player_move_block", Map.of(
                "player", uuid(player.id()), "from", block(from.x(), from.y(), from.z()),
                "to", block(to.x(), to.y(), to.z())))) return AuthoritativeMovement.Cancel.MOVE_BLOCK;
        return next.cancelMovement(player, move);
    }

    @Override public List<PreparedCohortService.Transfer> transfers(long tick,
            List<PreparedCohortService.Player> players) throws IOException {
        return next.transfers(tick, players);
    }

    @Override public void transferred(PreparedCohortService.TransferResult result) throws IOException {
        next.transferred(result);
    }

    @Override public void changedWorld(PreparedCohortService.Player player,String from)throws IOException {
        next.changedWorld(player,from);
    }

    @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
            calcite.wire.PlayCommandSuggestions.Request request)throws IOException {
        return next.suggestions(player,request);
    }
    @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
            calcite.wire.PlayCommandSuggestions.Request request,
            java.util.function.Supplier<List<PreparedCohortService.Player>> roster)throws IOException {
        return next.suggestions(player,request,roster);
    }
    @Override public Optional<String> preprocessCommand(PreparedCohortService.Player player,String command)throws IOException{
        return next.preprocessCommand(player,command);
    }
    @Override public Optional<List<byte[]>> command(PreparedCohortService.Player player, String command) throws IOException {
        return next.command(player, command);
    }
    @Override public int operatorLevel(UUID id) { return next.operatorLevel(id); }
    @Override public PreparedCohortService.PlacementDecision blockPlacement(PreparedCohortService.BlockPlacement event)throws IOException {
        if (!plugins.listens("block_place")) return next.blockPlacement(event);
        var fields = Map.of("player", uuid(event.player().id()), "pos", position(event.pos()),
                "against", position(event.against()), "state", integer(event.state()));
        var result = plugins.dispatch(new PluginEvent("block_place", PluginEvent.Scope.REGION, true,
                event.cancelled(), fields, Set.of("state")));
        byte[] state = result.fields().get("state");
        int value = state.length == 4 ? ByteBuffer.wrap(state).order(ByteOrder.LITTLE_ENDIAN).getInt() : event.state();
        if (value < 0 || value >= calcite.world.VanillaWorldRegistries.v26_4_1().blockStates().size())
            value = event.state();
        return next.blockPlacement(new PreparedCohortService.BlockPlacement(event.player(), event.pos(),
                event.against(), value, result.cancelled()));
    }
    @Override public boolean listensForStockBlockPlaced(){return plugins.listens("block_placed")||next.listensForStockBlockPlaced();}
    @Override public void stockBlockPlaced(PreparedCohortService.StockBlockPlaced event)throws IOException{
        var player=event.player();var connection=player.connection();
        if(noticeWorld!=null&&connection!=null&&connection.peer()!=null&&connection.state()!=null&&connection.state().live()
                &&connection.protocolState()==CalciteV1AdmissionView.PLAY&&player.selectorJoined()>0&&plugins.listens("block_placed")){
            // Trusted SPI identifies the admitted world by its resource key,
            // not an invented guest handle; the tick is the actual host owner turn.
            plugins.dispatch(new PluginEvent("block_placed",PluginEvent.Scope.REGION,false,Map.of(
                    "player",uuid(player.id()),"world",player.dimension().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    "pos",position(event.pos()),"against",position(event.against()),"state",integer(event.state()),
                    "hand",integer(event.hand().ordinal()),"item",event.item().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    "tick",ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(plugins.tick()).array()),Set.of()));
        }
        next.stockBlockPlaced(event);
    }
    @Override public boolean listensForStockMenuDrop(){return next.listensForStockMenuDrop();}
    @Override public PreparedCohortService.StockMenuDropDecision stockMenuDrop(PreparedCohortService.StockMenuDrop event)throws IOException{return next.stockMenuDrop(event);}
    @Override public boolean listensForStockCrafted(){return plugins.listens("player_crafted")||next.listensForStockCrafted();}
    @Override public void stockCrafted(PreparedCohortService.StockCrafted event)throws IOException{
        var player=event.player();var connection=player.connection();
        if(noticeWorld!=null&&connection!=null&&connection.peer()!=null&&connection.state()!=null&&connection.state().live()
                &&connection.protocolState()==CalciteV1AdmissionView.PLAY&&player.selectorJoined()>0&&plugins.listens("player_crafted")){
            // The current SPI's existing 1 MiB event cap and saved stock
            // codec remain authoritative; a notice must never veto the click.
            try {
                var fields=new java.util.LinkedHashMap<String,byte[]>();
                var grid=new java.util.LinkedHashMap<String,calcite.wire.NbtCodec.Tag>();
                for(int i=0;i<event.grid().size();i++){
                    var part=calcite.world.StockItemData.toSavedPlay(event.grid().get(i));
                    if(part!=null)grid.put(Integer.toString(i),part);
                }
                var product=calcite.world.StockItemData.toSavedPlay(event.result());
                if(product!=null){
                    fields.put("player",uuid(player.id()));
                    fields.put("recipe",event.recipe().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    fields.put("result",calcite.wire.NbtCodec.writeNetwork(product));
                    fields.put("grid",calcite.wire.NbtCodec.writeNetwork(new calcite.wire.NbtCodec.CompoundTag(grid)));
                    fields.put("width",integer(event.width()));fields.put("batch",integer(event.batch()));fields.put("batches",integer(event.batches()));
                    fields.put("button",integer(event.button()));fields.put("action",integer(event.action()));
                    long bytes=fields.values().stream().mapToLong(value->value.length).sum();
                    if(bytes<=PluginEvent.MAX_EVENT_BYTES)
                        plugins.dispatch(new PluginEvent("player_crafted",PluginEvent.Scope.REGION,false,fields,Set.of()));
                }
            }catch(IOException unsupported){/* no widened stock encoding authority */}
        }
        next.stockCrafted(event);
    }
    @Override public boolean listensForInventoryClick(){return next.listensForInventoryClick();}
    @Override public boolean inventoryClick(PreparedCohortService.InventoryClick event)throws IOException{
        return next.inventoryClick(event);
    }
    @Override public PreparedCohortService.BreakDecision blockBreak(PreparedCohortService.BlockBreak event)throws IOException {
        if (!plugins.listens("block_break")) return next.blockBreak(event);
        var result = plugins.dispatch(new PluginEvent("block_break", PluginEvent.Scope.REGION, true,
                event.cancelled(), Map.of("player", uuid(event.player().id()), "pos", position(event.pos()),
                "state", integer(event.state()), "clear_drops", new byte[]{(byte)(event.clearDrops() ? 1 : 0)}),
                Set.of("clear_drops")));
        byte[] clear = result.fields().get("clear_drops");
        return next.blockBreak(new PreparedCohortService.BlockBreak(event.player(), event.pos(), event.state(),
                event.drops(), result.cancelled(), event.clearDrops() || clear.length == 1 && clear[0] != 0));
    }
    @Override public boolean allowProjectileHit(String dimension,calcite.runtime.LiveItemEntities.ProjectileImpact impact)throws IOException {
        if (plugins.listens("projectile_hit")) {
            var fields = new java.util.HashMap<String, byte[]>();
            fields.put("projectile", uuid(impact.projectileUuid()));
            if (impact.entity() != null) fields.put("entity", integer(impact.entity()));
            if (impact.block() != null) fields.put("pos", position(impact.block()));
            if (cancel("projectile_hit", fields)) return false;
        }
        return next.allowProjectileHit(dimension,impact);
    }
    @Override public boolean allowNaturalSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)throws IOException {
        return !spawnCancelled(spawn, 0) && next.allowNaturalSpawn(dimension,spawn);
    }
    @Override public boolean allowBreedingSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)throws IOException {
        return !spawnCancelled(spawn, 3) && next.allowBreedingSpawn(dimension,spawn);
    }

    private boolean spawnCancelled(calcite.runtime.LiveItemEntities.NaturalSpawn spawn, int reason) {
        if (!plugins.listens("entity_spawn")) return false;
        var at = spawn.position();
        return cancel("entity_spawn", Map.of("entity", uuid(spawn.uuid()),
                "type", spawn.type().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "pos", vector(at.x(), at.y(), at.z()), "reason", integer(reason)));
    }
    @Override public Optional<List<byte[]>> command(PreparedCohortService.Player player,String command,
            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws IOException {
        return next.command(player,command,players,access);
    }
    @Override public calcite.wire.CommandTreePacket.Tree commandTree(PreparedCohortService.Player player,
            calcite.wire.CommandTreePacket.Tree stock) { return next.commandTree(player, stock); }

    @Override public boolean enablesSameStockRegistryRefresh(){return next.enablesSameStockRegistryRefresh();}
    @Override public boolean requestsSameStockRegistryRefresh(long tick,PreparedCohortService.Player player){return next.requestsSameStockRegistryRefresh(tick,player);}
    @Override public boolean requiresFullStockRegistryRoster(){return next.requiresFullStockRegistryRoster();}
    @Override public boolean allowsEmptyStockRegistryRefresh(){return next.allowsEmptyStockRegistryRefresh();}
    @Override public boolean prepareSameStockRegistryRefresh(List<PreparedCohortService.Player> roster){return next.prepareSameStockRegistryRefresh(roster);}
    @Override public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players)throws IOException{
        return continuePlaying(tick,players,false);
    }
    @Override public boolean continuePlaying(long tick, List<PreparedCohortService.Player> players,boolean registryPending) throws IOException {
        if(chunkSessions!=null)chunkSessions.settle(plugins);
        if(noticeWorld!=null) {
            observePlayerLevels(players);
            equipmentNotices.refresh(plugins,players,pendingEquipment);
            for(var event:noticeWorld.drainStockStateNotices())if(plugins.listens(event.name()))plugins.dispatch(event);
            noticeWorld.stockStateNotices(plugins.listens("world_state_change")||plugins.listens("game_rule_change"));
        }
        pendingEquipment=EMPTY_EQUIPMENT;
        presence.update(players);
        return next.continuePlaying(tick,players,registryPending);
    }

    @Override public List<byte[]> scoreboardJoinState()throws IOException{return next.scoreboardJoinState();}
    @Override public int locatorTeamColor(String profile){return next.locatorTeamColor(profile);}
    @Override public calcite.runtime.StockSignedMessageCommands.Names shutdownNames(List<PreparedCohortService.Player> players) {
        return next.shutdownNames(players);
    }

    @Override public void stopped() throws IOException {
        if(chunkSessions!=null){
            try{chunkSessions.settle(plugins);}
            finally{chunkSessions.close();chunkSessions=null;}
        }
        noticeWorld=null;
        levelsHeard=false;toldLevels=Map.of();
        equipmentNotices.clear();pendingEquipment=EMPTY_EQUIPMENT;
        plugins.bindStockWorldState(null);
        presence.update(List.of());
        next.stopped();
    }

    /**
     * Native notify_level_changes: tell an observed net level transition only
     * once at the existing settled player barrier. A newly listening host or
     * newly admitted session starts from the actual current balance.
     * This is the trusted SPI projection, not a newer guest ABI declaration.
     */
    private void observePlayerLevels(List<PreparedCohortService.Player> players) {
        if(!plugins.listens("player_level_change")){
            levelsHeard=false;toldLevels=Map.of();return;
        }
        boolean fresh=!levelsHeard;
        var current=new java.util.LinkedHashMap<LevelSession,Integer>();
        var identities=new java.util.HashSet<UUID>();
        for(var player:players){
            if(!identities.add(player.id()))throw new IllegalArgumentException("repeated player in owner snapshot");
            var connection=player.connection();
            // Only the already admitted, live stock player owner. Detached
            // previews/stale sockets cannot acquire a level observation.
            if(connection==null||connection.peer()==null||connection.state()==null||!connection.state().live()
                    ||connection.protocolState()!=CalciteV1AdmissionView.PLAY||player.selectorJoined()<=0
                    ||player.entity()<0||player.level()<0||player.food()<0||!Float.isFinite(player.health()))continue;
            var session=new LevelSession(player.id(),player.entity(),connection.liveConnection());
            current.put(session,player.level());
        }
        // Validate the whole real roster before handing any receipt to a
        // listener. Preserve the owner snapshot's order exactly.
        var previous=toldLevels;toldLevels=Map.copyOf(current);levelsHeard=true;
        for(var row:current.entrySet()){
            Integer old=fresh?null:previous.get(row.getKey());
            int now=row.getValue();
            if(old!=null&&old!=now)
                plugins.dispatch(new PluginEvent("player_level_change",PluginEvent.Scope.REGION,false,
                        Map.of("player",uuid(row.getKey().player()),"old_level",integer(old),"new_level",integer(now)),Set.of()));
        }
    }

    private boolean cancel(String name, Map<String, byte[]> fields) {
        if (!plugins.listens(name)) return false;
        return plugins.dispatch(new PluginEvent(name, PluginEvent.Scope.REGION, true, fields, Set.of())).cancelled();
    }

    @Override public void interacted(PreparedCohortService.Interaction interaction) throws IOException {
        next.interacted(interaction);
    }
    @Override public boolean allowInteraction(PreparedCohortService.Interaction interaction) throws IOException {
        return !cancelled(interaction) && next.allowInteraction(interaction);
    }

    @Override public boolean allowResidentInteraction(PreparedCohortService.ResidentInteraction interaction) throws IOException {
        return !useCancelled(interaction.source().id(), interaction.target(), interaction.request())
                && next.allowResidentInteraction(interaction);
    }

    /** Dispatch a use event. Attacks remain on the downstream path. */
    public boolean cancelled(PreparedCohortService.Interaction interaction) {
        Objects.requireNonNull(interaction);
        var request = interaction.request();
        var source = interaction.source();
        var target = interaction.target();
        if (request.entity() != target.entity() || source.id().equals(target.id())
                || !source.dimension().equals(target.dimension()))
            throw new IllegalArgumentException("inconsistent paired interaction");
        return useCancelled(source.id(), target.id(), request);
    }

    private boolean useCancelled(UUID source, UUID target, PlayPeerInteraction.Request request) {
        if (request.kind() != PlayPeerInteraction.Kind.INTERACT) return false;
        if (request.hand() != 0 && request.hand() != 1) throw new IllegalArgumentException("invalid hand");
        // Java SPI fields use UUIDs as two little-endian i64 words and hand as a little-endian i32.
        var fields = Map.of("player", uuid(source), "entity", uuid(target), "hand",
                ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(request.hand()).array());
        return plugins.dispatch(new PluginEvent("player_interact_entity", PluginEvent.Scope.REGION,
                true, false, fields, Set.of())).cancelled();
    }

    private static byte[] uuid(UUID id) {
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static byte[] integer(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
    }
    private static byte[] position(BlockPos pos) {
        return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(pos.x()).putInt(pos.y()).putInt(pos.z()).array();
    }
    private static byte[] block(double x, double y, double z) {
        return position(new BlockPos((int)Math.floor(x), (int)Math.floor(y), (int)Math.floor(z)));
    }
    private static byte[] vector(double x, double y, double z) {
        return ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putDouble(x).putDouble(y).putDouble(z).array();
    }
}
