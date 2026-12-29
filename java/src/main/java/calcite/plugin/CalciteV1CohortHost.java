package calcite.plugin;

import calcite.plugin.CalciteV1Catalog;
import calcite.plugin.CalciteV1Chat;
import calcite.plugin.CalciteV1AdmissionView;
import calcite.plugin.CalciteV1JoinQuit;
import calcite.plugin.CalciteV1PlayerView;
import calcite.plugin.CalciteV1Core;
import calcite.plugin.CalciteV1EndpointSession;
import calcite.plugin.CalciteV1EventRegistration;
import calcite.plugin.CalciteV1WorldBlocks;
import calcite.wire.NbtCodec;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Explicit owner-thread host for operator-supplied ABI modules. Routes global
 * read-only built-ins and global tasks to the same endpoints that ran on_load.
 */
public final class CalciteV1CohortHost implements AutoCloseable {
    private static final int EVENT = 0, TASK = 2, TICK_START = 39, TICK_END = 40,
            SERVER_STARTED = 42, SERVER_STOPPING = 43;
    private static final byte[] EMPTY = new byte[0];

    public record Delivery(String plugin, int kind, long target, int status, byte[] output,
                           List<CalciteV1Core.Log> logs, Optional<String> fault) {
        public Delivery {
            output = output.clone(); logs = List.copyOf(logs); Objects.requireNonNull(fault);
        }
        @Override public byte[] output() { return output.clone(); }
    }

    public record CommandDelivery(int status, List<CalciteV1Commands.Reply> replies, List<CalciteV1Core.Log> logs) {
        public CommandDelivery { replies = List.copyOf(replies); logs = List.copyOf(logs); }
    }

    private record Loaded(CalciteV1ModuleSession module, CalciteV1EventRegistration.Plan plan) {
        CalciteV1EndpointSession endpoint() {
            if (module.faultLimitReached()) throw new IllegalStateException("plugin fault limit reached");
            return module.session();
        }
        void close() { module.close(); }
    }
    private final Thread owner = Thread.currentThread();
    private final CalciteV1EndpointSession.Services services;
    private final Map<String, Loaded> plugins = new LinkedHashMap<>();
    private final CalciteV1ConnectionPosts connectionPosts;
    private final CalciteV1GuestMailbox guestMail;
    private final java.util.function.LongSupplier tickClock;
    private final boolean realAnchor;
    private final CalciteV1InventoryClick.SnapshotSequence inventorySnapshots=new CalciteV1InventoryClick.SnapshotSequence(0);
    private calcite.plugin.CalciteV1ConfigurationChannels channels=new calcite.plugin.CalciteV1ConfigurationChannels();
    private long nextSubscription, now, lastTick = -1;
    private boolean tickOpen;
    private boolean started, busy, closed;

    /** The caller owns the services and must use them on this thread. */
    public CalciteV1CohortHost(CalciteV1EndpointSession.Services services){this(services,null);}
    public CalciteV1CohortHost(CalciteV1EndpointSession.Services services,calcite.plugin.CalciteV1ConnectionPosts.Sink sink){
        this(services,sink,System::nanoTime,true);
    }
    /** Existing owner only. Controlled clock for native mailbox fixture, not a guest setting. */
    CalciteV1CohortHost(CalciteV1EndpointSession.Services services,calcite.plugin.CalciteV1ConnectionPosts.Sink sink,
                        java.util.function.LongSupplier clock){
        this(services,sink,clock,false);
    }
    private CalciteV1CohortHost(CalciteV1EndpointSession.Services services,calcite.plugin.CalciteV1ConnectionPosts.Sink sink,
                                java.util.function.LongSupplier clock,boolean realAnchor){
        this.tickClock=clock;this.realAnchor=realAnchor;
        guestMail=new CalciteV1GuestMailbox(()->List.copyOf(plugins.keySet()),plugins::containsKey,clock,id->{
            var loaded=plugins.get(id);return loaded==null?null:loaded.module().session().rawTick();
        });
        connectionPosts=new calcite.plugin.CalciteV1ConnectionPosts(()->channels,sink);
        this.services = Objects.requireNonNull(services);
    }

    /** Load an admitted backend in caller-supplied order. */
    private CalciteV1VirtualMenus virtualMenus;
    void bindVirtualMenus(CalciteV1VirtualMenus menus){idle();if(started||!plugins.isEmpty())throw new IllegalStateException("menu owner already started");virtualMenus=Objects.requireNonNull(menus);}
    public Delivery loadTrusted(String id, long granted, long features,
            CalciteV1PluginRuntime.Factory factory, long tick) throws IOException {
        idle();
        if (started || plugins.containsKey(id) || tick < now)
            throw new IllegalStateException("invalid load phase, duplicate plugin, or decreasing tick");
        if (id == null || !id.matches("[a-z][a-z0-9_-]{0,63}") || id.equals("minecraft") || id.equals("calcite"))
            throw new IllegalArgumentException("invalid plugin ID");
        busy = true;
        CalciteV1ModuleSession module = null;
        try {
            module = CalciteV1ModuleSession.open(id, granted, features, factory,
                    new CalciteV1EventRegistration.Binding(nextSubscription, Map.of(),channels), services);
            module.bindOptionalRawTickBudget(id,tickClock,realAnchor);
            if(module.stockMenuProfile()){
                if(virtualMenus==null)throw new IOException("no live stock menu owner");
                module.session().bindVirtualMenus(virtualMenus);
            }
            module.session().bindConnectionPosts(connectionPosts);
            module.session().bindGuestMail(guestMail);
            var result = module.session().load(tick);
            now = tick;
            if (result.status() >= 0) {
                var plan = module.session().registrations().orElseThrow();
                nextSubscription = plan.nextSubscription();
                channels=channels.with(plan);
                plugins.put(id, new Loaded(module, plan));
                module = null;
            }
            return delivery(id, -1, 0, result);
        } finally {
            try { if (module != null) module.close(); }
            finally { busy = false; }
        }
    }

    /** A ready cut contains only locally admitted immutable candidates. No live service is
     * lent during registration preparation; an unsuccessful candidate leaves the old guest live. */
    record MenuReload(String id,long granted,long features,CalciteV1PluginRuntime.StockMenuFactory replacement,String from){}
    private record StagedMenu(MenuReload request,Loaded old,Loaded next){}
    Set<String> reloadMenus(List<MenuReload> ready,long tick)throws IOException{
        idle();
        if(!started||tickOpen||tick<now||virtualMenus==null)throw new IllegalStateException("invalid reload barrier");
        now=tick;
        var staged=new ArrayList<StagedMenu>();
        var replaced=new java.util.LinkedHashSet<String>();
        try{
            // Exactly this list, never a second read of the producer queue during callbacks.
            for(var request:ready){
                var old=plugins.get(request.id());
                if(old==null||!old.module().stockMenuProfile()||!old.plan().channels().isEmpty())continue;
                CalciteV1ModuleSession candidate=null;
                try{
                    candidate=CalciteV1ModuleSession.open(request.id(),request.granted(),request.features(),request.replacement(),
                            new CalciteV1EventRegistration.Binding(nextSubscription,Map.of(),channels),null);
                    if(!candidate.stockMenuProfile())throw new IOException("replacement is not a stock menu profile");
                    candidate.session().stageMenuLoad();
                    var result=candidate.session().load(tick);
                    if(result.status()<0)continue;
                    var plan=candidate.session().registrations().orElseThrow();
                    if(!plan.channels().isEmpty())continue;
                    nextSubscription=plan.nextSubscription();
                    staged.add(new StagedMenu(request,old,new Loaded(candidate,plan)));candidate=null;
                }catch(IOException|RuntimeException failure){System.err.println("plugin "+request.id()+" reload refused: "+failure);}
                finally{if(candidate!=null)candidate.close();}
            }
            // The native ready cut closes every arriving version's old interactive view
            // before any candidate is made live. The old callback remains addressable here.
            var due=new ArrayList<StagedMenu>();
            for(var item:staged){
                if(plugins.get(item.request().id())==item.old()&&virtualMenus.prepareReload(item.request().id()))
                    due.add(item);
            }
            for(var item:due){
                String id=item.request().id();
                if(plugins.get(id)!=item.old())continue;
                busy=true;
                try{
                    // Existing unload/close revokes all per-plugin transient services. No
                    // queued post from that incarnation may be presented to its successor.
                    try{item.old().endpoint().unload(tick);}
                    catch(RuntimeException failure){System.err.println("plugin "+id+" reload unload failed: "+failure);}
                    finally{item.old().close();}
                    guestMail.forget(id);connectionPosts.forget(id);
                    lateStateNotices.values().removeIf(late->late.owner()==item.old());
                    item.next().endpoint().activateMenuLoad(services,virtualMenus,connectionPosts,guestMail);
                    plugins.put(id,item.next());replaced.add(id);
                    call(id,10,0,item.request().from().getBytes(java.nio.charset.StandardCharsets.UTF_8),tick);
                }finally{busy=false;}
            }
            return Set.copyOf(replaced);
        }finally{
            for(var item:staged){
                virtualMenus.finishReload(item.request().id());
                if(!replaced.contains(item.request().id()))item.next().close();
            }
        }
    }

    public List<Delivery> start(long tick) {
        idle();
        if (started || tick < now) throw new IllegalStateException("invalid start phase or decreasing tick");
        busy = true;
        try {
            started = true; now = tick;
            return dispatch(SERVER_STARTED, emptyFrame(), tick);
        } finally { busy = false; }
    }

    /** Convenience for callers without a separate simulation phase. */
    public List<Delivery> tick(long tick, long gameTime) {
        var deliveries = new ArrayList<>(beginTick(tick, gameTime));
        deliveries.addAll(endTick(tick, gameTime));
        return List.copyOf(deliveries);
    }

    /** Begin before world and player simulation. */
    public List<Delivery> beginTick(long tick, long gameTime) {
        idle();
        if (!started || tickOpen || tick <= lastTick || tick < now) throw new IllegalStateException("invalid tick");
        busy = true;
        try {
            now = lastTick = tick;
            tickOpen = true;
            for(var loaded:plugins.values()){var meter=loaded.module().session().rawTick();if(meter!=null)meter.begin(tick);}
            connectionPosts.drain(plugins::containsKey);
            var deliveries = new ArrayList<Delivery>();
            guestMail.drain(message->deliveries.add(call(message.recipient(),3,message.channel(),message.payload(),tick)));
            byte[] frame = tickFrame(gameTime);
            deliveries.addAll(dispatch(TICK_START, frame, tick));
            for (long id : services.tasks().ready(tick)) {
                // Native no-entry budget skip is different from a callback that ran and faulted.
                // Mail and earlier tasks can cause it. Decide before consuming the current task
                // so the skipped one-shot keeps its original schedule and can still be cancelled.
                var due = services.tasks().takeDue(tick,id,plugin->{
                    var loaded=plugins.get(plugin);
                    if(loaded==null||loaded.module().faultLimitReached())return true;
                    var meter=loaded.module().session().rawTick();
                    return meter==null||!meter.active(tick)||!meter.hardSpent();
                });
                if (due.isEmpty()) continue;
                var firing = due.get();
                if (!plugins.containsKey(firing.plugin())) continue;
                deliveries.add(call(firing.plugin(), TASK, Integer.toUnsignedLong(firing.callbackBits()), firing.captures(), tick));
            }
            return List.copyOf(deliveries);
        } finally { busy = false; }
    }

    boolean hasRegionalMessages(){return guestMail.hasRegional();}
    /** End-of-peer turn, after current departures/reconnections/dimensions have been published. */
    void regionalMessages(CalciteV1PlayerView players,long tick){
        idle();
        if(!started||!tickOpen||tick!=lastTick)throw new IllegalStateException("invalid message barrier");
        busy=true;
        try{
            guestMail.drainRegional(message->{
                if(message.chunk()!=null)return services.worldBlocks()!=null&&services.worldBlocks().currentMailChunk(message.chunk());
                if(message.resident()!=null){
                    var current=players.entity(message.resident().entity());
                    return message.resident().matches(current)&&current.saved()!=null;
                }
                var subject=players.session(CalciteV1.Scope.REGION.code(),message.player());
                return subject!=null&&!subject.departing();
            },message->{
                var loaded=plugins.get(message.recipient());
                if(loaded==null)return;
                try{
                    if(message.chunk()!=null){
                        var target=message.chunk();
                        if(services.worldBlocks()==null||!services.worldBlocks().currentMailChunk(target))return;
                        var region=CalciteV1AdmissionView.Region.forOwner(target.region(),target.world());
                        loaded.endpoint().chunkMessage(region,players,target,message.channel(),message.payload(),tick);
                    }else if(message.resident()!=null){
                        var snapshot=message.resident();
                        var current=players.entity(snapshot.entity());
                        if(!snapshot.matches(current)||current.saved()==null)return;
                        var region=CalciteV1AdmissionView.Region.forOwner(current.region(),current.world());
                        loaded.endpoint().residentMessage(region,players,snapshot,message.channel(),message.payload(),tick);
                    }else{
                        var target=players.session(CalciteV1.Scope.REGION.code(),message.player());
                        if(target==null||target.departing())return;
                        var region=CalciteV1AdmissionView.Region.forOwner(target.region(),target.world());
                        loaded.endpoint().playerMessage(region,players,message.player(),message.channel(),message.payload(),tick);
                    }
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(message.recipient());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+message.recipient()+" failed: "+failure);
                }
            });
        }finally{busy=false;}
    }

    /** End after world and player simulation. */
    public List<Delivery> endTick(long tick, long gameTime) {
        idle();
        if (!started || !tickOpen || tick != lastTick || tick < now) throw new IllegalStateException("invalid tick end");
        busy = true;
        try {
            if(guestMail.hasRegional())guestMail.discardRegional();
            tickOpen = false;
            return dispatch(TICK_END, tickFrame(gameTime), tick);
        } finally {
            for(var loaded:plugins.values()){var meter=loaded.module().session().rawTick();if(meter!=null)meter.end();}
            busy = false;
        }
    }

    /** Dispatch a trusted, pre-encoded NBT frame for a read-only global built-in. */
    public List<Delivery> dispatchGlobal(int event, byte[] frame, long tick) {
        idle();
        if (!started || tick < now) throw new IllegalStateException("invalid dispatch phase or decreasing tick");
        if (event < 0 || event >= CalciteV1Catalog.EVENTS.size()) throw new IllegalArgumentException("unknown event");
        var type = CalciteV1Catalog.EVENTS.get(event);
        if ((type.scopesMask() & 2) == 0 || type.cancellable() || type.fields().stream().anyMatch(CalciteV1Catalog.Field::mutable))
            throw new IllegalArgumentException("event requires a different scope or editable event binding");
        if (Objects.requireNonNull(frame).length > 65_536) throw new IllegalArgumentException("input exceeds one page");
        busy = true;
        try { now = tick; return dispatch(event, frame.clone(), tick); }
        finally { busy = false; }
    }

    boolean hasStockWorldStateProfile(){idle();return plugins.values().stream().anyMatch(p->p.module().stockWorldStateProfile());}
    java.util.Optional<calcite.world.PreparedOverworldEnvironment.Weather> chooseStockWeather(long world,
            calcite.world.PreparedOverworldEnvironment.Weather proposed,long tick){
        idle();if(!started||tick<now)throw new IllegalArgumentException("invalid weather event cut");
        if(plugins.values().stream().noneMatch(p->p.module().stockWorldStateProfile()&&p.plan().eventMasks().getOrDefault(38L,0)!=0))
            return Optional.of(proposed);
        busy=true;
        try{
            now=tick;
            var input=frame(Map.of("world",new NbtCodec.LongTag(world),"raining",new NbtCodec.ByteTag((byte)(proposed.raining()?1:0)),
                    "thundering",new NbtCodec.ByteTag((byte)(proposed.thundering()?1:0))));
            var plans=plugins.values().stream().filter(p->p.module().stockWorldStateProfile()).map(Loaded::plan).toList();
            var active=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet()));
            var dispatcher=new CalciteV1LiveEvents((route,scope,bytes,edits)->{
                var loaded=plugins.get(route.plugin());
                if(loaded==null)return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.SKIPPED,0);
                try{
                    var result=loaded.endpoint().stockWeatherEvent(route.target(),bytes,edits,tick);
                    return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.RETURNED,result.status());
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());loaded.close();
                    return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.FAULT_DISABLED,-19);
                }
            },CalciteV1LiveEvents.basicValues(),active);
            var outcome=dispatcher.dispatch(38,CalciteV1.Scope.GLOBAL,input);
            if(outcome.cancelled())return Optional.empty();
            var changed=(NbtCodec.CompoundTag)NbtCodec.readNetwork(outcome.input());
            boolean rain=((NbtCodec.ByteTag)changed.children().get("raining")).value()!=0;
            boolean thunder=((NbtCodec.ByteTag)changed.children().get("thundering")).value()!=0;
            return Optional.of(new calcite.world.PreparedOverworldEnvironment.Weather(proposed.clearTime(),proposed.rainTime(),proposed.thunderTime(),rain,thunder,proposed.dirty()));
        }catch(IOException malformed){throw new UncheckedIOException(malformed);}
        finally{busy=false;}
    }
    boolean listensStockStateNotices(){
        idle();return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(80L,0)!=0||p.plan().eventMasks().getOrDefault(81L,0)!=0);
    }
    record StockNotice(int event,Map<String,NbtCodec.Tag> fields){
        StockNotice{
            if(event!=80&&event!=81)throw new IllegalArgumentException("invalid stock state event");
            fields=Map.copyOf(fields);
        }
        Object subject(){return fields.get(event==80?"world":"rule");}
        Object field(){return event==80?fields.get("what"):null;}
    }
    // The concrete Loaded owner is the reload epoch, not a textual plugin ID.
    // These records cannot survive host replacement, faults or a closed module.
    private record LateNotice(Loaded owner,int priorities,StockNotice notice){}
    private record LateKey(Loaded owner,int priorities,int event,Object subject,Object field){}
    private final LinkedHashMap<LateKey,LateNotice> lateStateNotices=new LinkedHashMap<>();
    private void retainLate(Loaded owner,int priorities,StockNotice notice){
        if(!plugins.containsValue(owner))return;
        var key=new LateKey(owner,priorities,notice.event(),notice.subject(),notice.field());
        var old=lateStateNotices.get(key);
        if(old!=null){
            var before=old.notice().fields().get("before");
            if(before.equals(notice.fields().get("after"))){lateStateNotices.remove(key);return;}
            var fields=new LinkedHashMap<>(notice.fields());fields.put("before",before);
            notice=new StockNotice(notice.event(),fields);
        }
        lateStateNotices.put(key,new LateNotice(owner,priorities,notice));
    }
    /** Native tell_state_changes: old missed routes first, then fresh owner changes.
     * A hard-spent raw meter is a skip, while a callback that ran and failed is not. */
    void stockStateNotices(List<StockNotice> fresh,long tick){
        idle();if(!started||tick<now)throw new IllegalArgumentException("invalid stock state cut");
        if(fresh.isEmpty()&&lateStateNotices.isEmpty())return;
        busy=true;
        try{
            now=tick;
            var active=CalciteV1EventRegistration.activeBuiltIns(plugins.values().stream().map(Loaded::plan).toList(),Set.copyOf(plugins.keySet()));
            var previous=List.copyOf(lateStateNotices.values());lateStateNotices.clear();
            for(var late:previous)if(plugins.containsValue(late.owner()))
                sendStateNotice(active,late.notice(),late.owner(),late.priorities(),tick);
            for(var notice:fresh)sendStateNotice(active,notice,null,15,tick);
        }finally{busy=false;}
    }
    private void sendStateNotice(CalciteV1EventRegistration.ActiveBuiltIns active,StockNotice notice,Loaded only,int priorities,long tick){
        var missed=new LinkedHashMap<Loaded,Integer>();
        byte[] bytes=frame(notice.fields());
        for(var route:active.routes(notice.event())){
            int bit=1<<route.priority().wire;
            if((priorities&bit)==0)continue;
            var loaded=plugins.get(route.plugin());
            if(loaded==null||only!=null&&loaded!=only)continue;
            var meter=loaded.module().session().rawTick();
            if(meter!=null&&meter.active(tick)&&meter.hardSpent()){
                missed.merge(loaded,bit,(a,b)->a|b);continue;
            }
            call(route.plugin(),EVENT,route.target(),bytes,tick);
        }
        for(var entry:missed.entrySet())retainLate(entry.getKey(),entry.getValue(),notice);
    }
    private List<Delivery> dispatch(int event, byte[] frame, long tick) {
        var plans = plugins.values().stream().map(Loaded::plan).toList();
        var active = CalciteV1EventRegistration.activeBuiltIns(plans, Set.copyOf(plugins.keySet()));
        var results = new ArrayList<Delivery>();
        for (var route : active.routes(event)) {
            if (plugins.containsKey(route.plugin())) results.add(call(route.plugin(), EVENT, route.target(), frame, tick));
        }
        return List.copyOf(results);
    }

    boolean listensForChat() {
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(10L,0)!=0);
    }

    public CalciteV1Chat.Decision chat(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
            long subject,String message,CalciteV1Chat.Decision initial,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid chat phase");
        busy=true;
        try{
            now=tick;var decision=initial;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(10);
            for(var route:routes){
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try{
                    int mask=loaded.plan().eventMasks().get(10L);
                    decision=loaded.endpoint().chat(region,players,subject,message,decision,route.priority(),mask,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return decision;
        }finally{busy=false;}
    }

    boolean listensForConsumption() {
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(18L,0)!=0);
    }

    boolean listensForStockMenuDrop(){return plugins.values().stream().anyMatch(p->p.module().stockMenuProfile()&&p.plan().eventMasks().getOrDefault(16L,0)!=0);}
    CalciteV1ItemDrop.Decision stockMenuDrop(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long subject,
                                            CalciteV1ItemDrop.Decision prior,long tick){
        idle();if(!started||tick<now)throw new IllegalStateException("invalid item drop phase");busy=true;
        try{now=tick;var decision=prior;
            var plans=plugins.values().stream().filter(p->p.module().stockMenuProfile()).map(Loaded::plan).toList();
            for(var route:CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(16)){
                var loaded=plugins.get(route.plugin());if(loaded==null||!loaded.module().stockMenuProfile())continue;
                try{decision=loaded.endpoint().stockMenuDrop(region,players,subject,decision,route.priority(),loaded.plan().eventMasks().get(16L),tick);}
                catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);return new CalciteV1ItemDrop.Decision(decision.stack(),true);
                }
            }
            return decision;
        }finally{busy=false;}
    }

    public boolean listensForInventoryClick(){
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(19L,0)!=0);
    }
    public boolean cancelInventoryClick(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long subject,
            CalciteV1InventoryClick.Input input,boolean cancelled,long tick){
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid inventory click phase");
        busy=true;
        try{
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(19);
            for(var route:routes){
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try{
                    cancelled=loaded.endpoint().cancelInventoryClick(region,players,subject,input,inventorySnapshots,
                            route.priority(),loaded.plan().eventMasks().get(19L),cancelled,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return cancelled;
        }finally{busy=false;}
    }

    public boolean cancelConsumption(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long subject,
            NbtCodec.CompoundTag item,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid item use phase");
        busy=true;
        try {
            now=tick;boolean cancelled=false;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(18);
            for(var route:routes){
                var loaded=plugins.get(route.plugin());
                if(loaded==null)continue;
                try{
                    int mask=loaded.plan().eventMasks().get(18L);
                    cancelled=loaded.endpoint().cancelConsumption(region,players,subject,item,route.priority(),mask,cancelled,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return cancelled;
        }finally{busy=false;}
    }

    boolean listensForHeldSelection() {
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(55L,0)!=0);
    }

    public boolean cancelHeldSelection(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
            long subject,int previous,int requested,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid held selection phase");
        busy=true;
        try {
            now=tick;boolean cancelled=false;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(55);
            for(var route:routes) {
                var loaded=plugins.get(route.plugin());
                if(loaded==null)continue;
                try {
                    int mask=loaded.plan().eventMasks().get(55L);
                    cancelled=loaded.endpoint().cancelHeldSelection(region,players,subject,previous,requested,
                            route.priority(),mask,cancelled,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return cancelled;
        }finally{busy=false;}
    }

    public List<String> playChannelNames(){return channels.playNames();}
    public List<String> configurationChannelNames(){return channels.names();}
    public boolean customPayload(CalciteV1AdmissionView.Net connection,String name,byte[] payload,long tick){
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid custom payload phase");
        var route=channels.find(name);
        if(route==null||!route.open(connection.protocolState()))return false;
        var loaded=plugins.get(route.plugin());
        if(loaded==null)return true;
        busy=true;
        try{
            now=tick;loaded.endpoint().customPayload(connection.withChannels(channels),route.index(),payload,tick);
        }catch(RuntimeException failure){
            if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
            plugins.remove(route.plugin());
            try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
            System.err.println("plugin "+route.plugin()+" failed: "+failure);
        }finally{busy=false;}
        return true;
    }

    public boolean listensForPistons(){
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(37L,0)!=0);
    }
    public boolean observesPistons(){
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault((long)CalciteV1EventMapping.PISTON_COMMITTED,0)!=0);
    }
    private static NbtCodec.IntArrayTag pos(calcite.game.BlockPos p){
        return new NbtCodec.IntArrayTag(new int[]{p.x(),p.y(),p.z()});
    }
    private static NbtCodec.ListTag positions(List<calcite.game.BlockPos> points){
        return new NbtCodec.ListTag(points.isEmpty()?0:11,points.stream().<NbtCodec.Tag>map(CalciteV1CohortHost::pos).toList());
    }
    public boolean pistonMove(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
                              calcite.runtime.LivePlayWorld.PistonPlan plan,long tick){
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid piston phase");
        var fields=new java.util.HashMap<String,NbtCodec.Tag>();
        fields.put("world",new NbtCodec.LongTag(region.world()));fields.put("pos",pos(plan.base()));
        fields.put("extending",new NbtCodec.ByteTag((byte)(plan.extending()?1:0)));
        fields.put("blocks",positions(plan.moved()));fields.put("destroyed",positions(plan.destroyed()));
        fields.put("affected",positions(plan.affected()));
        return pistonEvent(37,region,players,fields,tick);
    }

    public void pistonCommitted(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
                                calcite.runtime.LivePlayWorld.PistonReceipt receipt,long tick){
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid piston phase");
        var fields=new java.util.HashMap<String,NbtCodec.Tag>();
        fields.put("world",new NbtCodec.LongTag(region.world()));fields.put("pos",pos(receipt.base()));
        fields.put("extending",new NbtCodec.ByteTag((byte)(receipt.extending()?1:0)));
        fields.put("blocks",positions(receipt.moved()));fields.put("destinations",positions(receipt.destinations()));
        fields.put("states",new NbtCodec.IntArrayTag(receipt.states().stream().mapToInt(Integer::intValue).toArray()));
        fields.put("destroyed",positions(receipt.destroyed()));
        pistonEvent(CalciteV1EventMapping.PISTON_COMMITTED,region,players,fields,tick);
    }

    private boolean pistonEvent(int event,CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
                                Map<String,NbtCodec.Tag> fields,long tick){
        var bytes=frame(fields);
        boolean cancelled=false;busy=true;
        try{
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(event);
            for(var route:routes){
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try{
                    cancelled=loaded.endpoint().pistonEvent(event,region,players,bytes,route.priority(),loaded.plan().eventMasks().get((long)event),cancelled,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());loaded.close();
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return cancelled;
        }finally{busy=false;}
    }

    public boolean listensForEntityDamage(){
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(25L,0)!=0);
    }

    public calcite.runtime.LiveItemEntities.DamageDecision entityDamage(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView directory,CalciteV1EntitySnapshot victim,long source,long attacker,
            calcite.runtime.LiveItemEntities.DamageDecision baseline,long tick){
        checkOwner();
        var decision=baseline;
        if(busy||closed||!started)return decision;
        if(tick<now)throw new IllegalStateException("invalid entity damage phase");
        busy=true;
        try{
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(25);
            for(var route:routes){
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try{
                    decision=loaded.endpoint().entityDamage(region,directory,victim,source,attacker,route.priority(),
                            loaded.plan().eventMasks().get(25L),decision,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());loaded.close();
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return decision;
        }finally{busy=false;}
    }

    public boolean listensForEntityHeal(){
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(27L,0)!=0);
    }

    public calcite.runtime.LiveItemEntities.HealDecision entityHeal(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView directory,CalciteV1EntitySnapshot victim,String reason,float amount,long tick){
        checkOwner();
        var decision=new calcite.runtime.LiveItemEntities.HealDecision(false,amount);
        if(busy||closed||!started)return decision;
        if(tick<now)throw new IllegalStateException("invalid entity heal phase");
        busy=true;
        try{
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(27);
            for(var route:routes){
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try{
                    decision=loaded.endpoint().entityHeal(region,directory,victim,reason,route.priority(),
                            loaded.plan().eventMasks().get(27L),decision,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());loaded.close();
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return decision;
        }finally{busy=false;}
    }

    public boolean listensForConfigurationStart(){
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(2L,0)!=0);
    }

    public void configurationStarted(CalciteV1AdmissionView.Net connection,calcite.wire.LoginPackets.Profile profile,long tick){
        configurationEvent(2,tick,(loaded,priority,mask)->loaded.endpoint().configurationStarted(connection.withChannels(channels),profile,priority,mask,tick));
    }

    public void resourcePackStatus(CalciteV1AdmissionView.Net connection,
            calcite.wire.ConfigurationPackets.ResourcePackReply reply, long tick) {
        configurationEvent(57,tick,(loaded,priority,mask)->loaded.endpoint().resourcePackStatus(connection.withChannels(channels),reply,priority,mask,tick));
    }

    @FunctionalInterface private interface ConfigurationDelivery{
        void send(Loaded loaded,CalciteV1JoinQuit.Priority priority,int subscriptions);
    }
    private void configurationEvent(int event,long tick,ConfigurationDelivery delivery){
        idle();
        if (!started || tick < now) throw new IllegalStateException("invalid configuration event phase");
        busy = true;
        try {
            now = tick;
            var plans = plugins.values().stream().map(Loaded::plan).toList();
            var routes = CalciteV1EventRegistration.activeBuiltIns(plans, Set.copyOf(plugins.keySet())).routes(event);
            for (var route : routes) {
                var loaded = plugins.get(route.plugin());
                if (loaded == null) continue;
                try {
                    delivery.send(loaded,route.priority(),loaded.plan().eventMasks().get((long)event));
                } catch (RuntimeException failure) {
                    if (failure instanceof CalciteV1WorldBlocks.CommitFailure) throw failure;
                    plugins.remove(route.plugin());
                    try { loaded.close(); } catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
                    System.err.println("plugin " + route.plugin() + " failed: " + failure);
                }
            }
        } finally { busy = false; }
    }

    public void resourcePackStatus(CalciteV1AdmissionView.Region region, CalciteV1PlayerView players,
            long subject, calcite.wire.ConfigurationPackets.ResourcePackReply reply, long tick) {
        idle();
        if (!started || tick < now) throw new IllegalStateException("invalid resource-pack phase");
        busy = true;
        try {
            now = tick;
            var plans = plugins.values().stream().map(Loaded::plan).toList();
            var routes = CalciteV1EventRegistration.activeBuiltIns(plans, Set.copyOf(plugins.keySet())).routes(57);
            for (var route : routes) {
                var loaded = plugins.get(route.plugin());
                if (loaded == null) continue;
                try {
                    loaded.endpoint().resourcePackStatus(region, players, subject, reply, route.priority(),
                            loaded.plan().eventMasks().get(57L), tick);
                } catch (RuntimeException failure) {
                    if (failure instanceof CalciteV1WorldBlocks.CommitFailure) throw failure;
                    plugins.remove(route.plugin());
                    try { loaded.close(); } catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
                    System.err.println("plugin " + route.plugin() + " failed: " + failure);
                }
            }
        } finally { busy = false; }
    }

    public boolean listensForMovement(boolean block) {
        long id = block ? 6L : 50L;
        return plugins.values().stream().anyMatch(p -> p.plan().eventMasks().getOrDefault(id, 0) != 0);
    }

    /** Movement runs before the accepted packet is snapped into the live player. */
    public calcite.game.AuthoritativeMovement.Cancel cancelMovement(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players, long subject, calcite.game.AuthoritativeMovement.Proposed move, long tick) {
        idle();
        if (!started || tick < now) throw new IllegalStateException("invalid movement phase");
        busy = true;
        try {
            now = tick;
            var plans = plugins.values().stream().map(Loaded::plan).toList();
            var hooks = CalciteV1EventRegistration.activeBuiltIns(plans, Set.copyOf(plugins.keySet()));
            for (var event : CalciteV1MovementDispatch.Event.values()) {
                if (event == CalciteV1MovementDispatch.Event.MOVE && !move.changesView()
                        || event == CalciteV1MovementDispatch.Event.MOVE_BLOCK && !move.crossesBlock()) continue;
                int id = event == CalciteV1MovementDispatch.Event.MOVE ? 50 : 6;
                boolean cancelled = false;
                for (var route : hooks.routes(id)) {
                    var loaded = plugins.get(route.plugin());
                    if (loaded == null) continue;
                    try {
                        cancelled = loaded.endpoint().cancelMovement(region, players, subject, event, move,
                                route.priority(), loaded.plan().eventMasks().get((long)id), cancelled, tick);
                    } catch (RuntimeException failure) {
                        if (failure instanceof CalciteV1WorldBlocks.CommitFailure) throw failure;
                        plugins.remove(route.plugin());
                        try { loaded.close(); } catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
                        System.err.println("plugin " + route.plugin() + " failed: " + failure);
                    }
                }
                if (cancelled) return event == CalciteV1MovementDispatch.Event.MOVE
                        ? calcite.game.AuthoritativeMovement.Cancel.MOVE : calcite.game.AuthoritativeMovement.Cancel.MOVE_BLOCK;
            }
            return calcite.game.AuthoritativeMovement.Cancel.NONE;
        } finally { busy = false; }
    }

    boolean listensForWorldChange() {
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(8L,0)!=0);
    }

    public void changedWorld(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long subject,
            long from,long to,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid world change phase");
        busy=true;
        try {
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(8);
            for(var route:routes) {
                var loaded=plugins.get(route.plugin());
                if(loaded==null)continue;
                try {
                    int mask=loaded.plan().eventMasks().get(8L);
                    loaded.endpoint().changedWorld(region,players,subject,from,to,route.priority(),mask,tick);
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
        }finally{busy=false;}
    }

    boolean listensForInteraction() {
        return plugins.values().stream().anyMatch(p -> p.plan().eventMasks().getOrDefault(13L, 0) != 0);
    }

    /** Synchronous region decision, in the same priority and load order as global events. */
    public boolean interactEntity(CalciteV1AdmissionView.Region region, CalciteV1PlayerView players,
                                  long source, long target, int hand, long tick) {
        idle();
        if (!started || tick < now) throw new IllegalStateException("invalid interaction phase");
        busy = true;
        try {
            now = tick;
            var plans = plugins.values().stream().map(Loaded::plan).toList();
            var routes = CalciteV1EventRegistration.activeBuiltIns(plans, Set.copyOf(plugins.keySet())).routes(13);
            boolean cancelled = false;
            for (var route : routes) {
                var loaded = plugins.get(route.plugin());
                if (loaded == null) continue;
                int mask = loaded.plan().eventMasks().get(13L);
                try {
                    var result = loaded.endpoint().interactEntity(region, players, source, target, hand,
                            route.priority(), mask, cancelled, tick);
                    if (result.result().status() >= 0) cancelled = result.cancelled();
                } catch (RuntimeException failure) {
                    if (failure instanceof CalciteV1WorldBlocks.CommitFailure) throw failure;
                    plugins.remove(route.plugin());
                    try { loaded.close(); } catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
                    System.err.println("plugin " + route.plugin() + " failed: " + failure);
                }
            }
            return cancelled;
        } finally { busy = false; }
    }

    public record Placement(int state,boolean cancelled) {}
    boolean listensForChunks() {
        return plugins.values().stream().anyMatch(p -> p.plan().eventMasks().containsKey(33L)
                || p.plan().eventMasks().containsKey(34L));
    }

    void chunkEvent(CalciteV1AdmissionView.Region region,long world,CalciteV1ChunkView.Location at,Boolean generated,
                    CalciteV1StockChunkRecords records,java.util.function.Supplier<calcite.world.ChunkNbtDocument> snapshot,long tick) {
        if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign chunk event owner");
        if(!started||closed||busy)return; // Calx does not dispatch inside another service call.
        busy=true;
        try {
            int id=generated==null?34:33;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            for(var route:CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(id)) {
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try(var event=records.begin(at,snapshot)) {
                    var fields=new java.util.HashMap<String,NbtCodec.Tag>();
                    fields.put("world",new NbtCodec.LongTag(world));
                    if(generated!=null)fields.put("generated",new NbtCodec.ByteTag((byte)(generated?1:0)));
                    fields.put("chunk",new NbtCodec.LongTag(event.handle));
                    var frame=NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));
                    loaded.endpoint().chunkEvent(region,route.target(),frame,tick);
                } catch(java.io.IOException invalid) {throw new IllegalStateException(invalid);}
                catch(RuntimeException failure) {
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());loaded.close();
                }
            }
        } finally { busy=false; }
    }

    /** Return whether the spawn remains cancelled after all registered listeners. */
    public boolean entitySpawn(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
            calcite.plugin.CalciteV1EntitySnapshot snapshot,int reason,boolean cancelled,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid spawn phase");
        busy=true;
        try {
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(23);
            for(var route:routes) {
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try {
                    int mask=loaded.plan().eventMasks().get(23L);
                    var result=loaded.endpoint().entitySpawn(region,players,snapshot,reason,route.priority(),mask,cancelled,tick);
                    if(result.result().status()>=0)cancelled=result.cancelled();
                }catch(RuntimeException failure) {
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin " + route.plugin() + " failed: " + failure);
                }
            }
            return cancelled;
        }finally{busy=false;}
    }

    public boolean projectileHit(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long projectile,
            long entity,calcite.world.BlockPos pos,boolean cancelled,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid projectile phase");
        busy=true;
        try {
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(29);
            for(var route:routes) {
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try {
                    int mask=loaded.plan().eventMasks().get(29L);
                    var result=loaded.endpoint().projectileHit(region,players,projectile,entity,pos,
                            route.priority(),mask,cancelled,tick);
                    if(result.result().status()>=0)cancelled=result.cancelled();
                }catch(RuntimeException failure) {
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return cancelled;
        }finally{busy=false;}
    }
    public record BreakDecision(boolean cancelled,boolean clearDrops) {}
    /** Dispatch the pre-break event using the generated stock drops. */
    public BreakDecision blockBreak(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long source,
            calcite.world.BlockPos pos,int state,List<NbtCodec.CompoundTag> drops,boolean cancelled,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid break phase");
        try {
            var tags=new ArrayList<NbtCodec.Tag>(drops);
            if(NbtCodec.writeNetwork(new NbtCodec.ListTag(tags.isEmpty()?0:10,tags)).length>65_000)
                return new BreakDecision(cancelled,false);
        }catch(IOException invalid){throw new UncheckedIOException(invalid);}
        busy=true;
        try {
            now=tick;boolean clear=false;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(14);
            for(var route:routes) {
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try {
                    int mask=loaded.plan().eventMasks().get(14L);
                    var result=loaded.endpoint().blockBreak(region,players,source,pos,state,clear?List.of():drops,
                            route.priority(),mask,cancelled,tick);
                    if(result.result().status()>=0){cancelled=result.cancelled();clear|=result.clearDrops();}
                }catch(RuntimeException failure) {
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return new BreakDecision(cancelled,clear);
        }finally{busy=false;}
    }
    /** Run placement listeners before the live block owner commits its edit. */
    public Placement blockPlacement(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long source,
            calcite.world.BlockPos pos,calcite.world.BlockPos against,int state,boolean cancelled,long tick) {
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid placement phase");
        busy=true;
        try {
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var routes=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet())).routes(15);
            for(var route:routes) {
                var loaded=plugins.get(route.plugin());if(loaded==null)continue;
                try {
                    int mask=loaded.plan().eventMasks().get(15L);
                    var result=loaded.endpoint().blockPlacement(region,players,source,pos,against,state,
                            route.priority(),mask,cancelled,tick);
                    if(result.result().status()>=0){state=result.state();cancelled=result.cancelled();}
                } catch(RuntimeException failure) {
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                }
            }
            return new Placement(state,cancelled);
        } finally {busy=false;}
    }

    public boolean listensForCommandPreprocess(){
        return plugins.values().stream().anyMatch(p->p.plan().eventMasks().getOrDefault(11L,0)!=0);
    }

    /** CAL-1635: an editable player event runs before parsing the final command, without
     * granting a console capability or changing the sender's authority. */
    public Optional<String> preprocessPlayerCommand(String line,long player,Set<String> stockRoots,
            CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long tick){
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid command preprocess phase");
        if(!listensForCommandPreprocess())return Optional.of(line);
        final byte[] frame;
        try{
            frame=calcite.wire.NbtCodec.writeNetwork(new calcite.wire.NbtCodec.CompoundTag(Map.of(
                    "player",new calcite.wire.NbtCodec.LongTag(player),"command",new calcite.wire.NbtCodec.StringTag(line))));
        }catch(IOException malformed){return Optional.empty();}
        if(frame.length>65_536)return Optional.empty();
        busy=true;
        try{
            now=tick;
            var plans=plugins.values().stream().map(Loaded::plan).toList();
            var active=CalciteV1EventRegistration.activeBuiltIns(plans,Set.copyOf(plugins.keySet()));
            var dispatcher=new CalciteV1LiveEvents((route,scope,input,edits)->{
                var loaded=plugins.get(route.plugin());
                if(loaded==null)return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.SKIPPED,0);
                try{
                    var result=loaded.endpoint().playerCommandPreprocess(region,players,player,route.target(),input,edits,tick);
                    return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.RETURNED,result.status());
                }catch(RuntimeException failure){
                    if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
                    plugins.remove(route.plugin());
                    try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
                    System.err.println("plugin "+route.plugin()+" failed: "+failure);
                    return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.FAULT_DISABLED,-19);
                }
            },(event,field,value)->{
                // The next callback receives the whole edited frame; do not accept
                // a string that would exceed the endpoint's bounded input.
                try{
                    byte[] proposed=calcite.wire.NbtCodec.writeNetwork(new calcite.wire.NbtCodec.CompoundTag(Map.of(
                            "player",new calcite.wire.NbtCodec.LongTag(player),"command",value)));
                    if(proposed.length<=65_536)return new CalciteV1LiveEvents.Converted(0,value);
                }catch(IOException malformed){/* length/layout refused */}
                return new CalciteV1LiveEvents.Converted(-1,null);
            },active);
            var outcome=dispatcher.dispatch(11,CalciteV1.Scope.REGION,frame,false,true,Set.of(),state->state,true);
            if(outcome.cancelled())return Optional.empty();
            if(!outcome.touched().contains("command"))return Optional.of(line);
            if(!(calcite.wire.NbtCodec.readNetwork(outcome.input()) instanceof calcite.wire.NbtCodec.CompoundTag result)
                    ||!(result.children().get("command") instanceof calcite.wire.NbtCodec.StringTag edited))return Optional.empty();
            String command=edited.value();
            if(command.trim().isEmpty()||command.length()>32767||command.chars().anyMatch(c->c<32||c==127||c==167))
                return Optional.empty();
            // The supplied slash is part of a registered plugin root, not a second
            // opportunity to strip the chat slash or bypass the permission projection.
            if(command.startsWith("/")&&(services.commands()==null||!services.commands().names(command,stockRoots)))
                return Optional.empty();
            return Optional.of(command);
        }catch(IOException malformed){return Optional.empty();}
        finally{busy=false;}
    }

    /** Resolve against the current registrations and execute exactly one authorized command. */
    public Optional<CommandDelivery> command(String line, CalciteV1Commands.Source source, Set<String> stockRoots,
            CalciteV1AdmissionView.Region region, CalciteV1PlayerView players, long tick) {
        idle();
        if (!started || tick < now) throw new IllegalStateException("invalid command phase");
        if (services.commands() == null) return Optional.empty();
        var resolved = services.commands().resolve(line, source, stockRoots);
        if (resolved.isEmpty()) return Optional.empty();
        var command = resolved.orElseThrow();
        var loaded = plugins.get(command.plugin());
        if (loaded == null) return Optional.empty();
        busy = true;
        try {
            now = tick;
            var result = !command.global()
                    ? loaded.endpoint().playerCommand(region, players, source.player(), command.handle(), command.input(), tick)
                    : source.player() != 0
                        ? loaded.endpoint().globalPlayerCommand(players, source.player(), command.handle(), command.input(), tick)
                        : loaded.endpoint().call(1, command.handle(), command.input(), tick);
            return Optional.of(new CommandDelivery(result.status(), result.replies(), result.logs()));
        } catch (RuntimeException failure) {
            if (failure instanceof CalciteV1WorldBlocks.CommitFailure) throw failure;
            plugins.remove(command.plugin());
            try { loaded.close(); }
            catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
            return Optional.of(new CommandDelivery(-19, List.of(), List.of()));
        } finally { busy = false; }
    }

    /** Resolve a live plugin argument and invoke only the restricted suggestion endpoint. */
    public Optional<calcite.wire.PlayCommandSuggestions.Response> suggestions(
            calcite.wire.PlayCommandSuggestions.Request request,CalciteV1Commands.Source source,Set<String> stockRoots,
            CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long tick){
        idle();
        if(!started||tick<now)throw new IllegalStateException("invalid command suggestion phase");
        if(services.commands()==null)return Optional.empty();
        var found=services.commands().suggest(request.command(),source,stockRoots);
        if(found.isEmpty())return Optional.empty();
        var suggestion=found.orElseThrow();var command=suggestion.command();
        var loaded=plugins.get(command.plugin());
        if(loaded==null)return Optional.empty();
        byte[] output=EMPTY;
        busy=true;
        try{
            now=tick;
            var result=loaded.endpoint().playerSuggestion(region,players,source.player(),command.handle(),command.input(),command.global(),tick);
            if(result.status()>=0)output=result.output();
        }catch(RuntimeException failure){
            if(failure instanceof CalciteV1WorldBlocks.CommitFailure)throw failure;
            plugins.remove(command.plugin());
            try{loaded.close();}catch(RuntimeException closeFailure){failure.addSuppressed(closeFailure);}
            System.err.println("plugin "+command.plugin()+" failed: "+failure);
        }finally{busy=false;}
        return Optional.of(CalciteV1Commands.suggestionResponse(request,suggestion.start(),output));
    }

    /** Project the active commands onto the stock tree for this sender. */
    public calcite.wire.CommandTreePacket.Tree commandTree(calcite.wire.CommandTreePacket.Tree stock,
                                                           CalciteV1Commands.Source source) {
        return commandTree(stock,source,Set.of());
    }

    public calcite.wire.CommandTreePacket.Tree commandTree(calcite.wire.CommandTreePacket.Tree stock,
                                                           CalciteV1Commands.Source source,Set<String> reservedRoots) {
        idle();
        if (!started || services.commands() == null) return stock;
        return services.commands().merge(stock,source,reservedRoots);
    }

    /** Dispatch join or quit and return the last accepted announcement component. */
    public java.util.Optional<calcite.wire.NbtCodec.Tag> joinQuit(CalciteV1AdmissionView.Region region,
            CalciteV1PlayerView players, long subject, CalciteV1JoinQuit.Event event,
            calcite.wire.NbtCodec.Tag message, long tick) {
        idle();
        if (!started || tick < now) throw new IllegalStateException("invalid presence phase");
        busy = true;
        try {
            now = tick;
            int eventId = event == CalciteV1JoinQuit.Event.JOIN ? 3 : 4;
            var plans = plugins.values().stream().map(Loaded::plan).toList();
            var routes = CalciteV1EventRegistration.activeBuiltIns(plans, Set.copyOf(plugins.keySet())).routes(eventId);
            var current = message;
            for (var route : routes) {
                var loaded = plugins.get(route.plugin());
                if (loaded == null) continue;
                try {
                    var result = loaded.endpoint().joinQuit(region, players, subject, event, route.priority(),
                            loaded.plan().eventMasks().get((long)eventId), current, CalciteV1JoinQuit.plainText(), tick);
                    if (result.result().status() >= 0 && result.changed()) current = result.message().orElse(null);
                } catch (RuntimeException failure) {
                    if (failure instanceof CalciteV1WorldBlocks.CommitFailure) throw failure;
                    plugins.remove(route.plugin());
                    try { loaded.close(); } catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
                    System.err.println("plugin " + route.plugin() + " failed: " + failure);
                }
            }
            return java.util.Optional.ofNullable(current);
        } finally { busy = false; }
    }

    void virtualMenuNotice(CalciteV1VirtualMenus.Notice notice,CalciteV1AdmissionView.Region region,
                           CalciteV1PlayerView directory,long subject,long tick){
        idle();var loaded=plugins.get(notice.plugin());if(loaded==null||!loaded.module().stockMenuProfile())return;
        busy=true;
        try{
            var mask=loaded.plan().eventMasks().getOrDefault(61L,0);
            for(var priority:CalciteV1JoinQuit.Priority.values())if((mask&(1<<priority.wire))!=0){
                long target=CalciteV1EventRegistration.target(61,priority,mask);
                loaded.endpoint().virtualMenuEvent(region,directory,subject,notice,target,tick);
            }
        }catch(RuntimeException failure){plugins.remove(notice.plugin());loaded.close();System.err.println("guest menu owner failed: "+failure);}
        finally{busy=false;}
    }

    private Delivery call(String plugin, int kind, long target, byte[] frame, long tick) {
        var loaded = plugins.get(plugin);
        try {
            var result = kind == EVENT ? loaded.endpoint().readOnlyGlobalEvent(target, frame, tick)
                    : loaded.endpoint().call(kind, target, frame, tick);
            return delivery(plugin, kind, target, result);
        }
        catch (RuntimeException failure) {
            if (failure instanceof CalciteV1WorldBlocks.CommitFailure) throw failure;
            plugins.remove(plugin);
            try { loaded.close(); }
            catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
            return new Delivery(plugin, kind, target, -19, EMPTY, List.of(), Optional.of(failure.toString()));
        }
    }

    /** Send server_stopping, then unload in reverse load order. */
    public List<Delivery> stop(long tick) {
        checkOwner();
        if (closed) return List.of();
        idle();
        if (tick < now) throw new IllegalArgumentException("decreasing stop tick");
        busy = true;
        var results = new ArrayList<Delivery>();
        try {
            if (started) results.addAll(dispatch(SERVER_STOPPING, emptyFrame(), tick));
            var order = new ArrayList<>(plugins.keySet());
            Collections.reverse(order);
            for (String id : order) {
                var loaded = plugins.remove(id);
                try { results.add(delivery(id, -1, 0, loaded.endpoint().unload(tick))); }
                catch (RuntimeException failure) {
                    results.add(new Delivery(id, -1, 0, -19, EMPTY, List.of(), Optional.of(failure.toString())));
                } finally {
                    try { loaded.close(); }
                    catch (RuntimeException failure) {
                        System.err.println("plugin " + id + " close failed: " + failure);
                    }
                }
            }
            return List.copyOf(results);
        } finally { connectionPosts.clear(); guestMail.clear(); lateStateNotices.clear(); busy = false; closed = true; }
    }

    private static Delivery delivery(String plugin, int kind, long target, CalciteV1EndpointSession.Result result) {
        return new Delivery(plugin, kind, target, result.status(), result.output(), result.logs(), Optional.empty());
    }

    private static byte[] emptyFrame() { return frame(Map.of()); }
    private static byte[] tickFrame(long time) { return frame(Map.of("tick", new NbtCodec.LongTag(time))); }
    private static byte[] frame(Map<String, NbtCodec.Tag> fields) {
        try { return NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields)); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("wrong plugin host owner");
    }
    private void idle() {
        checkOwner();
        if (closed || busy) throw new IllegalStateException("plugin host closed or re-entered");
        var retired = new ArrayList<String>();
        for (var entry : plugins.entrySet()) {
            if (!entry.getValue().module().faultLimitReached()) continue;
            retired.add(entry.getKey());
            try {
                try { entry.getValue().module().session().disable(); }
                finally { entry.getValue().close(); }
            }
            catch (RuntimeException failure) { System.err.println("plugin " + entry.getKey() + " close failed: " + failure); }
            System.err.println("plugin " + entry.getKey() + " disabled after repeated faults");
        }
        for (String id : retired) plugins.remove(id);
        if(!retired.isEmpty())lateStateNotices.values().removeIf(late->!plugins.containsValue(late.owner()));
    }

    @Override public void close() { stop(now); }
}
