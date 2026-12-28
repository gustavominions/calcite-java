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
    private final Map<UUID,View> active=new LinkedHashMap<>();
    private final ArrayDeque<Notice> notices=new ArrayDeque<>();
    private long sequence,handles;
    CalciteV1VirtualMenus(Function<UUID,PreparedCohortService.Player> players){this.players=Objects.requireNonNull(players);}
    void enable(String plugin){check();enabled.add(plugin);}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign menu owner");}
    boolean hasOffers(){check();return !active.isEmpty();}
    boolean enabled(String plugin){check();return enabled.contains(plugin);}
    private long handle(){if(handles>=0xffff_ffffL)throw new IllegalStateException("menu handle exhausted");return CalciteV1.Handle.make(5,++handles,0x400000).raw();}
    private boolean current(PreparedCohortService.Player p){var now=players.apply(p.id());return now!=null&&now.entity()==p.entity()&&now.selectorEntered()==p.selectorEntered()&&now.dimension().equals(p.dimension());}
    record Notice(String plugin,PreparedCohortService.Player player,long view,long key,int size,boolean interactive,LocalStockMenu.Event event,long snapshot){}
    private final class View implements LocalStockMenu.HeldOwner {
        final String plugin;final PreparedCohortService.Player p;final long view,key;final int size;final boolean interactive;
        List<Stack> image;LocalStockMenu menu;LocalStockMenu.Close retirement;boolean offered,opened;
        View(String plugin,Draft d)throws IOException{
            this.plugin=plugin;p=d.player;view=d.view;key=d.key;size=d.slots.size();interactive=(d.put|d.take)!=0;image=copy(d.slots);
            menu=new LocalStockMenu(p.id(),p.selectorEntered(),d.title,image,d.put,d.take,(prior,next)->{
                if(!getAsBoolean()||!image.equals(prior)||notices.size()>=4096)return false;image=copy(next);return true;
            },event->{
                if(event.phase()==LocalStockMenu.Phase.OPENED)opened=true;
                if(event.phase()==LocalStockMenu.Phase.CLOSED||event.phase()==LocalStockMenu.Phase.REJECTED)active.remove(p.id(),this);
                if(notices.size()>=4096)throw new IllegalStateException("virtual menu notification limit");
                notices.addLast(new Notice(plugin,p,view,key,size,interactive,event,handle()));
            },this);
        }
        @Override public boolean getAsBoolean(){return enabled.contains(plugin);}
        @Override public LocalStockMenu.Lease hold(LocalStockMenu exact,LocalStockMenu.Close close)throws IOException{
            check();if(exact!=menu||active.get(p.id())!=this||retirement!=null||!getAsBoolean())throw new IOException("stale guest menu owner");
            retirement=close;return ()->{check();retirement=null;};
        }
    }
    Optional<LocalStockMenu> offer(PreparedCohortService.Player p){
        check();var v=active.get(p.id());if(v==null||v.offered)return Optional.empty();
        if(!current(v.p)||p.entity()!=v.p.entity()||p.selectorEntered()!=v.p.selectorEntered()||!p.dimension().equals(v.p.dimension())||!v.getAsBoolean()){
            active.remove(p.id(),v);return Optional.empty();
        }
        v.offered=true;return Optional.of(v.menu);
    }
    List<Notice> drain(){check();var out=List.copyOf(notices);notices.clear();return out;}
    void retire()throws IOException{
        check();for(var v:List.copyOf(active.values()))if(v.retirement!=null&&!v.retirement.close())throw new IOException("guest menu cursor return refused");
    }
    void disable(String plugin){check();enabled.remove(plugin);}
    Stage stage(String plugin,CalciteV1PlayerView playerView,CalciteV1AdmissionView admission){check();return new Stage(plugin,playerView,admission);}
    private static List<Stack> copy(List<Stack> slots){return Collections.unmodifiableList(new ArrayList<>(slots));}
    private static final class Draft {
        PreparedCohortService.Player player;long handle,view,key,put,take,revision;String title;
        List<Stack> slots;View editing;boolean closing;
    }
    final class Stage {
        final String plugin;final CalciteV1PlayerView playerView;final CalciteV1AdmissionView admission;
        Draft draft;boolean ended;
        Stage(String plugin,CalciteV1PlayerView players,CalciteV1AdmissionView admission){this.plugin=plugin;this.playerView=players;this.admission=admission;}
        boolean owns(long raw){return draft!=null&&draft.handle==raw&&!draft.closing;}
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
                    if(draft!=null)return CONFLICT;
                    if(!new CalciteV1.Handle(a[0]).isKind(1))return BAD_HANDLE;
                    var p=player(a[0]);if(p==null)return STALE;if(active.containsKey(p.id()))return CONFLICT;
                    var menu=new CalciteV1.Handle(a[1]);if(!menu.isKind(6)||menu.generation()!=13||menu.index()>Integer.MAX_VALUE)return BAD_HANDLE;
                    var table=CalciteV1StockRegistries.table(12);String name=table==null?null:table.name((int)menu.index());
                    int n=size(name);if(n==0)return CalciteV1.UNSUPPORTED;
                    if(!fits(memory,a[2],a[3])||!fits(memory,a[4],8))return BAD_ARGUMENT;
                    String t=title(memory,a[2],a[3]);if(t==null)return CalciteV1.UNSUPPORTED;
                    var d=new Draft();d.player=p;d.handle=handle();d.title=t;d.slots=new ArrayList<>(Collections.nCopies(n,null));draft=d;word(memory,a[4],d.handle);return 0;
                }
                if(id==222||id==223){
                    if(draft!=null)return CONFLICT;if(!new CalciteV1.Handle(a[0]).isKind(1))return BAD_HANDLE;
                    var p=player(a[0]);if(p==null)return STALE;
                    var v=active.get(p.id());if(v==null||v.view!=a[1]||v.menu.isClosed()||!v.opened)return STALE;
                    if(!v.plugin.equals(plugin))return DENIED;
                    if(id==222&&!fits(memory,a[2],8))return BAD_ARGUMENT;
                    var d=new Draft();d.player=p;d.editing=v;d.view=v.view;d.revision=v.menu.revision();d.slots=new ArrayList<>(v.menu.snapshot());d.closing=id==223;
                    if(!d.closing){d.handle=handle();word(memory,a[2],d.handle);}draft=d;return 0;
                }
                if(!new CalciteV1.Handle(a[0]).isKind(5))return BAD_HANDLE;
                if(!owns(a[0]))return STALE;var d=draft;
                if(id==221){
                    if(d.editing!=null)return DENIED;if(d.view!=0)return CONFLICT;if(a[1]<0||!fits(memory,a[2],8))return BAD_ARGUMENT;
                    if(sequence==Long.MAX_VALUE)return BUDGET;d.view=++sequence;d.key=a[1];word(memory,a[2],d.view);return 0;
                }
                if(id==425){
                    if(d.editing!=null)return DENIED;if(d.view==0)return CONFLICT;
                    if((a[1]|a[2])>>>d.slots.size()!=0)return BAD_ARGUMENT;d.put=a[1];d.take=a[2];return 0;
                }
                if(id==231){
                    if(d.editing==null)return DENIED;if(d.slots.size()==5)return CalciteV1.UNSUPPORTED;
                    if(!fits(memory,a[1],a[2]))return BAD_ARGUMENT;
                    String t=title(memory,a[1],a[2]);if(t==null)return CalciteV1.UNSUPPORTED;d.title=t;return 0;
                }
                if(id==68)return d.slots.size();
                if(a[1]<0||a[1]>=d.slots.size())return BAD_ARGUMENT;
                if(id==69){if(!fits(memory,a[2],a[3]))return BAD_ARGUMENT;return core.give(memory,a[2],a[3],item(d.slots.get((int)a[1])));}
                if(id==70){
                    if(!fits(memory,a[2],a[3])||a[3]>65536)return BAD_ARGUMENT;
                    Stack stack=null;if(a[3]!=0){var tag=readNetwork(Arrays.copyOfRange(memory,(int)a[2],(int)(a[2]+a[3])));
                        if(!(tag instanceof CompoundTag compound))return BAD_ARGUMENT;var read=StockItemData.fromSavedPlay(compound);
                        if(read.partial()||read.stack()==null||StockItemData.encodingError(read.stack())!=null||calcite.wire.ScalarItemStacks.builtin().scalarLimitError(read.stack())!=null)return BAD_ARGUMENT;stack=read.stack();
                        if(!StockItemData.toSavedPlay(stack).equals(compound))return CalciteV1.UNSUPPORTED;
                    }d.slots.set((int)a[1],stack);return 0;
                }
                return CalciteV1.UNSUPPORTED;
            }catch(IOException|IllegalArgumentException invalid){return LAYOUT;}
        }
        boolean finish(boolean accept){
            if(ended)throw new IllegalStateException("menu stage retired");ended=true;var d=draft;
            if(!accept||d==null)return true;
            if(!enabled(plugin)||!current(d.player))return false;
            try{
                if(d.editing!=null)return d.closing?d.editing.menu.close(d.revision):d.editing.menu.edit(d.revision,d.slots,d.title);
                if(d.view==0||active.containsKey(d.player.id())||active.size()>=1024)return false;
                var v=new View(plugin,d);active.put(d.player.id(),v);return true;
            }catch(IOException|IllegalArgumentException invalid){return false;}
        }
    }
    static byte[] item(Stack s)throws IOException{return s==null?EMPTY:writeNetwork(StockItemData.toSavedPlay(s));}
    private static int size(String name){if(name==null)return 0;if(name.equals("minecraft:hopper"))return 5;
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
