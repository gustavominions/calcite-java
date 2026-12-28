package calcite.plugin;

import calcite.runtime.LocalStockMenu;
import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.function.Function;
import static calcite.wire.NbtCodec.*;

/** Explicit owner-confined stock virtual-menu subset. No guest handle survives a callback except
 * the tracked view number tied to its exact plugin and admitted player incarnation. */
final class CalciteV1VirtualMenus {
    private static final int BAD_ARGUMENT=-1,BAD_HANDLE=-2,STALE=-3,DENIED=-10,CONFLICT=-12,BUDGET=-15,LAYOUT=-14;
    private static final byte[] EMPTY=new byte[0];
    private final Thread owner=Thread.currentThread();
    private final Function<UUID,PreparedCohortService.Player> players;
    private final Set<String> enabled=new HashSet<>();
    private final Map<UUID,View> active=new LinkedHashMap<>(),replacements=new LinkedHashMap<>();
    private final java.util.function.Consumer<Notice> notify;
    private long sequence,handles;
    CalciteV1VirtualMenus(Function<UUID,PreparedCohortService.Player> players,java.util.function.Consumer<Notice> notify){this.players=Objects.requireNonNull(players);this.notify=Objects.requireNonNull(notify);}
    void enable(String plugin){check();enabled.add(plugin);}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign menu owner");}
    boolean hasOffers(){check();return !active.isEmpty()||!replacements.isEmpty();}
    boolean enabled(String plugin){check();return enabled.contains(plugin);}
    private long handle(){if(handles>=0xffff_ffffL)throw new IllegalStateException("menu handle exhausted");return CalciteV1.Handle.make(5,++handles,0x400000).raw();}
    private boolean current(PreparedCohortService.Player p){var now=players.apply(p.id());return now!=null&&now.entity()==p.entity()&&now.selectorEntered()==p.selectorEntered()&&now.dimension().equals(p.dimension());}
    record Notice(String plugin,PreparedCohortService.Player player,long view,long key,int size,boolean interactive,LocalStockMenu.Event event,long snapshot){}
    private final class View implements LocalStockMenu.HeldOwner {
        final String plugin;final PreparedCohortService.Player p;final long view,key;final int size;final boolean interactive;
        LocalStockMenu menu;LocalStockMenu.Close retirement;boolean offered,opened;final boolean failed;final View replaces;
        View(String plugin,Draft d)throws IOException{
            this.plugin=plugin;p=d.player;failed=d.failed;replaces=d.replacing;view=d.view;key=d.key;size=d.slots.size();interactive=(d.put|d.take)!=0;
            menu=LocalStockMenu.memoryOwned(p.id(),p.selectorEntered(),d.title,d.slots,d.put,d.take,event->{
                if(event.phase()==LocalStockMenu.Phase.OPENED)opened=true;
                if(event.phase()==LocalStockMenu.Phase.CLOSED||event.phase()==LocalStockMenu.Phase.REJECTED){active.remove(p.id(),this);replacements.remove(p.id(),this);}
                notify.accept(new Notice(plugin,p,view,key,size,interactive,event,handle()));
            },this);
        }
        @Override public boolean getAsBoolean(){return enabled.contains(plugin);}
        @Override public boolean synchronous(){return true;}
        @Override public boolean replaces(LocalStockMenu prior){
            check();return replaces!=null&&replaces.menu==prior&&active.get(p.id())==replaces&&replacements.get(p.id())==this
                    &&replaces.plugin.equals(plugin)&&current(p)&&getAsBoolean()&&!prior.isClosed();
        }
        @Override public Optional<LocalStockMenu> replacement(LocalStockMenu exact){
            check();var next=replacements.get(p.id());
            if(exact!=menu||next==null||next.replaces!=this||next.offered)return Optional.empty();
            return offerView(next,p);
        }
        @Override public boolean admit(LocalStockMenu exact){
            check();if(exact!=menu||!current(p)||!getAsBoolean())return false;
            if(replaces==null)return active.get(p.id())==this;
            if(replacements.get(p.id())!=this||!replaces.menu.isClosed()||active.containsKey(p.id()))return false;
            replacements.remove(p.id(),this);active.put(p.id(),this);return true;
        }
        @Override public LocalStockMenu.Lease hold(LocalStockMenu exact,LocalStockMenu.Close close)throws IOException{
            check();if(exact!=menu||active.get(p.id())!=this||retirement!=null||!getAsBoolean())throw new IOException("stale guest menu owner");
            retirement=close;return ()->{check();retirement=null;};
        }
    }
    Optional<LocalStockMenu> offer(PreparedCohortService.Player p){
        check();var pending=replacements.get(p.id());var v=pending!=null?pending:active.get(p.id());
        return v==null||v.offered?Optional.empty():offerView(v,p);
    }
    private Optional<LocalStockMenu> offerView(View v,PreparedCohortService.Player p){
        if(v.offered)return Optional.empty();
        if(!current(v.p)||p.entity()!=v.p.entity()||p.selectorEntered()!=v.p.selectorEntered()||!p.dimension().equals(v.p.dimension())||!v.getAsBoolean()){
            v.menu.rejectBeforeOpen(false);active.remove(p.id(),v);replacements.remove(p.id(),v);return Optional.empty();
        }
        v.offered=true;if(v.failed){v.menu.rejectBeforeOpen(true);return Optional.empty();}return Optional.of(v.menu);
    }
    void departing(PreparedCohortService.Player p){
        check();var pending=replacements.get(p.id());
        if(pending!=null&&pending.p.entity()==p.entity()&&pending.p.selectorEntered()==p.selectorEntered())pending.menu.rejectBeforeOpen(false);
        var v=active.get(p.id());if(v!=null&&!v.offered&&v.p.entity()==p.entity()&&v.p.selectorEntered()==p.selectorEntered())v.menu.rejectBeforeOpen(false);
    }
    void retire()throws IOException{
        check();for(var v:List.copyOf(active.values()))if(v.retirement!=null&&!v.retirement.close())throw new IOException("guest menu cursor return refused");
    }
    void disable(String plugin){check();enabled.remove(plugin);}
    Stage stage(String plugin,CalciteV1PlayerView playerView,CalciteV1AdmissionView admission){check();return new Stage(plugin,playerView,admission);}
    private static final class Draft {
        PreparedCohortService.Player player;long handle,view,key,put,take,revision;String title;
        List<Stack> slots;View editing,replacing;boolean closing,failed;
    }
    final class Stage {
        final String plugin;final CalciteV1PlayerView playerView;final CalciteV1AdmissionView admission;
        final LinkedHashMap<UUID,Draft> drafts=new LinkedHashMap<>();
        final HashMap<Long,Draft> handlesById=new HashMap<>();boolean ended;int budget=8*1_048_576;
        private boolean reserve(long bytes){if(bytes<0||bytes>budget)return false;budget-=(int)bytes;return true;}
        private void add(Draft d){drafts.put(d.player.id(),d);if(d.handle!=0)handlesById.put(d.handle,d);}
        private int failWrite(Draft d,int status){d.failed=true;return status;}
        Stage(String plugin,CalciteV1PlayerView players,CalciteV1AdmissionView admission){this.plugin=plugin;this.playerView=players;this.admission=admission;}
        private PreparedCohortService.Player player(long h){
            if(playerView==null||admission==null||!enabled(plugin))return null;
            var p=playerView.session(CalciteV1.Scope.REGION.code(),h);
            if(p==null||p.departing()||!admission.owns(p))return null;
            var live=players.apply(p.identity().uuid());
            return live!=null&&current(live)&&live.selectorEntered()>0&&live.motion().loaded()&&!live.motion().awaitingTeleport()?live:null;
        }
        int call(CalciteV1Core core,int id,byte[] memory,long[] a){
            if(ended)return CalciteV1.STALE_CONTEXT;
            try{
                if(id==71){
                    if(!new CalciteV1.Handle(a[0]).isKind(1))return BAD_HANDLE;
                    var p=player(a[0]);if(p==null)return STALE;if(drafts.containsKey(p.id())||replacements.containsKey(p.id()))return CONFLICT;
                    var replacing=active.get(p.id());
                    if(replacing!=null&&(!replacing.plugin.equals(plugin)||!current(replacing.p)||replacing.p.entity()!=p.entity()||replacing.p.selectorEntered()!=p.selectorEntered()||!replacing.opened||!replacing.getAsBoolean()||!replacing.menu.canChange(replacing.menu.revision())))return CONFLICT;
                    if(drafts.size()>=64)return BUDGET;
                    var menu=new CalciteV1.Handle(a[1]);if(!menu.isKind(6)||menu.generation()!=13||menu.index()>Integer.MAX_VALUE)return BAD_HANDLE;
                    var table=CalciteV1StockRegistries.table(12);String name=table==null?null:table.name((int)menu.index());
                    int n=size(name);if(n==0)return CalciteV1.UNSUPPORTED;
                    if(!fits(memory,a[2],a[3])||!fits(memory,a[4],8))return BAD_ARGUMENT;
                    String t=title(memory,a[2],a[3]);if(t==null)return CalciteV1.UNSUPPORTED;if(!reserve(a[3]))return BUDGET;
                    var d=new Draft();d.player=p;d.replacing=replacing;d.handle=handle();d.title=t;d.slots=new ArrayList<>(Collections.nCopies(n,null));add(d);word(memory,a[4],d.handle);return 0;
                }
                if(id==222||id==223){
                    if(a[1]<=0)return BAD_ARGUMENT;if(!new CalciteV1.Handle(a[0]).isKind(1))return BAD_HANDLE;
                    var p=player(a[0]);if(p==null)return STALE;
                    if(drafts.containsKey(p.id())||replacements.containsKey(p.id()))return CONFLICT;if(drafts.size()>=64)return BUDGET;
                    var v=active.get(p.id());if(v==null||v.view!=a[1]||v.menu.isClosed()||!v.opened)return STALE;
                    if(!v.plugin.equals(plugin))return DENIED;if(!v.menu.canChange(v.menu.revision()))return CONFLICT;
                    if(id==222&&!fits(memory,a[2],8))return BAD_ARGUMENT;
                    var d=new Draft();d.player=p;d.editing=v;d.view=v.view;d.revision=v.menu.revision();d.slots=new ArrayList<>(v.menu.snapshot());d.closing=id==223;
                    if(!d.closing){long bytes=0;for(var stack:d.slots)bytes+=item(stack).length;if(!reserve(bytes))return BUDGET;d.handle=handle();word(memory,a[2],d.handle);}add(d);return 0;
                }
                if(!new CalciteV1.Handle(a[0]).isKind(5))return BAD_HANDLE;
                var d=handlesById.get(a[0]);if(d==null)return STALE;
                if(id==221){
                    if(d.editing!=null)return DENIED;if(d.view!=0)return CONFLICT;if(a[1]<0||!fits(memory,a[2],8))return BAD_ARGUMENT;
                    if(sequence==Long.MAX_VALUE)return BUDGET;d.view=++sequence;d.key=a[1];word(memory,a[2],d.view);return 0;
                }
                if(id==425){
                    if(d.editing!=null)return DENIED;if(d.view==0)return CONFLICT;if(d.slots.size()==3)return CalciteV1.UNSUPPORTED;
                    if((a[1]|a[2])>>>d.slots.size()!=0)return BAD_ARGUMENT;d.put=a[1];d.take=a[2];return 0;
                }
                if(id==231){
                    if(d.editing==null)return DENIED;if(d.slots.size()<9)return failWrite(d,CalciteV1.UNSUPPORTED);
                    if(!fits(memory,a[1],a[2]))return failWrite(d,BAD_ARGUMENT);
                    try{String t=title(memory,a[1],a[2]);if(t==null)return failWrite(d,CalciteV1.UNSUPPORTED);if(!reserve(a[2]))return failWrite(d,BUDGET);d.title=t;return 0;}
                    catch(IOException|IllegalArgumentException invalid){return failWrite(d,LAYOUT);}
                }
                if(id==68)return d.slots.size();
                if(a[1]<0||a[1]>=d.slots.size())return id==70?failWrite(d,BAD_ARGUMENT):BAD_ARGUMENT;
                if(id==69){if(!fits(memory,a[2],a[3]))return BAD_ARGUMENT;return core.give(memory,a[2],a[3],item(d.slots.get((int)a[1])));}
                if(id==70){
                    if(!fits(memory,a[2],a[3])||a[3]>65536)return failWrite(d,BAD_ARGUMENT);
                    try{Stack stack=null;if(a[3]!=0){var tag=readNetwork(Arrays.copyOfRange(memory,(int)a[2],(int)(a[2]+a[3])));
                        if(!(tag instanceof CompoundTag compound))return failWrite(d,BAD_ARGUMENT);var read=StockItemData.fromSavedPlay(compound);
                        if(read.partial()||read.stack()==null||StockItemData.encodingError(read.stack())!=null||!validMenuStack(read.stack()))return failWrite(d,BAD_ARGUMENT);stack=read.stack();
                        if(!StockItemData.toSavedPlay(stack).equals(compound))return failWrite(d,CalciteV1.UNSUPPORTED);
                    }if(!reserve(a[3]))return failWrite(d,BUDGET);d.slots.set((int)a[1],stack);return 0;}
                    catch(IOException|IllegalArgumentException invalid){return failWrite(d,LAYOUT);}
                }
                return CalciteV1.UNSUPPORTED;
            }catch(IOException|IllegalArgumentException invalid){return LAYOUT;}
        }
        boolean finish(boolean accept){
            if(ended)throw new IllegalStateException("menu stage retired");ended=true;
            if(!accept||drafts.isEmpty())return true;
            if(!enabled(plugin))return false;
            var opened=new LinkedHashMap<UUID,View>();var replacing=new LinkedHashMap<UUID,View>();var queued=new ArrayList<Draft>();
            try{
                // Prepare all distinct held owners before any queue is changed. Failed writes
                // poison only their native draft (tracked failed opens still report REJECTED).
                for(var d:drafts.values()){
                    if(!current(d.player))return false;
                    if(d.editing!=null){if(!d.failed&&(!d.editing.menu.canChange(d.revision)||active.get(d.player.id())!=d.editing))return false;continue;}
                    if(d.view==0||replacements.containsKey(d.player.id()))return false;
                    if(d.replacing!=null){
                        if(active.get(d.player.id())!=d.replacing||!d.replacing.menu.canChange(d.replacing.menu.revision()))return false;
                        replacing.put(d.player.id(),new View(plugin,d));
                    }else{
                        if(active.containsKey(d.player.id())||active.size()+opened.size()>=1024)return false;
                        opened.put(d.player.id(),new View(plugin,d));
                    }
                }
                for(var d:drafts.values())if(d.editing!=null&&!d.failed){
                    boolean ok=d.closing?d.editing.menu.close(d.revision):d.editing.menu.edit(d.revision,d.slots,d.title);
                    if(!ok){for(var prior:queued)prior.editing.menu.cancelQueued(prior.revision);return false;}queued.add(d);
                }
                active.putAll(opened);replacements.putAll(replacing);return true;
            }catch(IOException|IllegalArgumentException invalid){for(var prior:queued)prior.editing.menu.cancelQueued(prior.revision);return false;}
        }
    }
    static boolean namespace(long raw){var handle=new CalciteV1.Handle(raw);return handle.isKind(5)&&handle.generation()==0x400000;}
    static byte[] item(Stack s)throws IOException{return s==null?EMPTY:writeNetwork(StockItemData.toSavedPlay(s));}
    /** The older scalar projection intentionally rejects bundle components. Admit only the
     * already supported stock bundle tree, checking its bare scalar stack and every child;
     * no other new component family or custom registry can pass this virtual-menu gate. */
    private static boolean validMenuStack(Stack stack)throws calcite.wire.ProtocolException {
        var items=calcite.wire.ScalarItemStacks.builtin();
        return validMenuStack(stack,items,new calcite.game.BundleContents(items),0);
    }
    private static boolean validMenuStack(Stack stack,calcite.wire.ScalarItemStacks items,
                                          calcite.game.BundleContents bundles,int depth)throws calcite.wire.ProtocolException {
        if(depth>64)return false;
        var bare=new ArrayList<calcite.wire.ScalarItemStacks.Change>();
        boolean hasBundle=false;
        for(var change:stack.patch()){
            if(change.component()==calcite.wire.ScalarItemStacks.Component.BUNDLE_CONTENTS){
                if(!bundles.isBundle(stack)||!(change.value() instanceof calcite.wire.ScalarItemStacks.BundleValue))return false;
                hasBundle=true;
            }else bare.add(change);
        }
        if(items.scalarLimitError(hasBundle?new Stack(stack.item(),stack.count(),bare):stack)!=null)return false;
        if(!hasBundle)return true;
        var nested=bundles.contents(stack);
        var weight=bundles.contentWeight(nested);
        if(weight.isEmpty()||weight.orElseThrow().compareTo(calcite.game.BundleContents.Weight.ONE)>0)return false;
        for(var child:nested)if(!validMenuStack(child,items,bundles,depth+1))return false;
        return true;
    }
    private static int size(String name){if(name==null)return 0;if(name.equals("minecraft:hopper"))return 5;if(name.equals("minecraft:anvil"))return 3;
        for(int i=1;i<=6;i++)if(name.equals("minecraft:generic_9x"+i))return i*9;return 0;}
    private static String title(byte[] memory,long p,long n)throws IOException{
        if(n>1024)return null;var tag=readNetwork(Arrays.copyOfRange(memory,(int)p,(int)(p+n)));
        if(tag instanceof StringTag s)return s.value().length()<=256?s.value():null;
        if(tag instanceof CompoundTag c&&c.children().size()==1&&c.children().get("text") instanceof StringTag s)return s.value().length()<=256?s.value():null;
        return null;
    }
    private static boolean fits(byte[] m,long p,long n){return p>=0&&n>=0&&p<=m.length&&n<=m.length-p;}
    private static void word(byte[] m,long p,long v){ByteBuffer.wrap(m,(int)p,8).order(ByteOrder.LITTLE_ENDIAN).putLong(v);}
}
