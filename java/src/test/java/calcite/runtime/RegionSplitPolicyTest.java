package calcite.runtime;

import calcite.game.AuthoritativeMovement.*;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkFeed;
import calcite.world.SavedChunkTicks;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Native D2616/src/test/layout.calx and the actual whole-owner layout publication. */
public final class RegionSplitPolicyTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static RegionLayout.Player at(int id,int dim,int x){return new RegionLayout.Player(id,dim,x,0,4,id);}
    private static final List<RegionLayout.Ticket> AREAS=List.of(new RegionLayout.Ticket(0,50,0,1),
            new RegionLayout.Ticket(0,90,0,1),new RegionLayout.Ticket(1,50,0,1));
    private static final List<List<RegionLayout.Player>> ROWS=List.of(List.of(),List.of(at(1,0,0)),
            List.of(at(1,0,0),at(2,0,2)),List.of(at(1,0,0),at(2,1,0)),List.of(at(1,0,0),at(2,0,50)),
            List.of(at(1,0,0),at(2,0,-80),at(3,1,0)),List.of(at(1,0,48),at(2,0,52)),List.of(at(1,1,0),at(2,1,50)));
    private static final List<String> EXPECTED=List.of("false false","false false","false false","false false",
            "true false","true false","false false","false true");
    private static void verify(RegionLayout.Snapshot layout,String wanted){
        eq(layout.playersApart(0)+" "+layout.playersApart(1),wanted);
        eq(layout.playersApart(2),false);
        for(int dim=0;dim<2;dim++){
            eq(layout.splitWorkRegions(dim),layout.playersApart(dim)?layout.regionsIn(dim):List.of());
            if(layout.playersApart(dim)&&layout.splitWorkRegions(dim).size()<2)throw new AssertionError("lost ticket region");
        }
    }
    private static void nativeRows(){
        var layout=new RegionLayout();
        for(int i=0;i<ROWS.size();i++){layout.update(ROWS.get(i),AREAS);verify(layout.snapshot(),EXPECTED.get(i));}
        // Native region layout merges across a transitive ticket bridge, not only direct player distances.
        layout.update(List.of(at(1,0,0),at(2,0,36)),List.of(new RegionLayout.Ticket(0,18,0,5)));
        eq(layout.snapshot().playersApart(0),false);
        layout.update(List.of(at(1,0,0),at(2,0,36)),List.of());eq(layout.snapshot().playersApart(0),true);
        eq(RegionLayout.ALL.regionsIn(0),List.of(RegionLayout.WHOLE)); // execution ownership remains whole
    }
    private record Point(int dim,int x,int z,int radius,boolean player){}
    private static void randomLayouts(){
        var random=new Random(1661);var layout=new RegionLayout();int cases=0;
        for(int r=0;r<1000;r++){
            var players=new ArrayList<RegionLayout.Player>();var tickets=new ArrayList<RegionLayout.Ticket>();
            var points=new ArrayList<Point>();int n=random.nextInt(40),m=random.nextInt(80);
            for(int i=0;i<n+m;i++){
                int d=random.nextInt(4),x=random.nextInt(-250,251),z=random.nextInt(-250,251),rad=random.nextInt(-1,9);
                points.add(new Point(d,x,z,Math.max(0,rad),i<n));
                if(i<n)players.add(new RegionLayout.Player(i,d,x,z,rad,i));else tickets.add(new RegionLayout.Ticket(d,x,z,rad));
            }
            Collections.shuffle(players,random);Collections.shuffle(tickets,random);layout.update(players,tickets);
            var snapshot=layout.snapshot();int dims=0;
            // Independent BFS connectivity over players + all ticket anchors.
            boolean[] seen=new boolean[points.size()];int[] bearing=new int[4];
            for(int i=0;i<points.size();i++)if(!seen[i]){
                var q=new ArrayDeque<Integer>();q.add(i);seen[i]=true;boolean player=false;
                while(!q.isEmpty()){
                    var a=points.get(q.removeFirst());player|=a.player;
                    for(int j=0;j<points.size();j++)if(!seen[j]){
                        var b=points.get(j);int reach=a.radius+b.radius+9;
                        if(a.dim==b.dim&&Math.abs(a.x-b.x)<=reach&&Math.abs(a.z-b.z)<=reach){seen[j]=true;q.add(j);}
                    }
                }
                if(player)bearing[points.get(i).dim]++;
            }
            for(int d=0;d<4;d++){
                boolean wanted=bearing[d]>=2;eq(snapshot.playersApart(d),wanted);
                eq(snapshot.splitWorkRegions(d),wanted?snapshot.regionsIn(d):List.of());if(wanted)dims++;cases++;
            }
            eq(snapshot.splitEligibleDimensions(),dims);
        }
        System.out.println(cases+" dimension policies match independent component search");
    }
    private static Snapshot motion(RegionLayout.Player p){
        var pos=new Vec3(p.x()*16-.0001+1,64,p.z()*16+1);var zero=new Vec3(0,0,0);
        var spec=new Profile(Mode.SPECTATOR,new Abilities(true,true,.05f),Posture.ON_FOOT,Body.PLAYER);
        return new Snapshot(new Physics(pos,zero,false,false,false,false,null,false),new Angles(0,0),spec,pos,pos,zero,0,0,0,false,0,true,false);
    }
    private static TicketedStockLevel level(ExecutorService jobs){
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos p){throw new AssertionError("layout must not load "+p);}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permitted){throw new AssertionError("layout must not generate "+p);}
        };
        var names=new SavedChunkTicks.Names(){public String name(int n){throw new AssertionError();}public int id(String n){throw new AssertionError();}};
        return new TicketedStockLevel(2,4,storage,p->{throw new AssertionError("layout must not generate "+p);},jobs,false,
                new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false));
    }
    private static List<Integer> livePolicy()throws Exception{
        try(var jobs=Executors.newSingleThreadExecutor();var overworld=level(jobs);var nether=level(jobs)){
            var levels=List.of(overworld,nether);
            for(var area:AREAS)levels.get(area.dim()).portalTicket(new ChunkPos(area.x(),area.z()));
            var previous=new HashMap<Integer,RegionLayout.Player>();var seen=new ArrayList<Integer>();
            var owner=Thread.currentThread();var number=new int[]{0};var scheduler=new WholeRegions<?>[1];
            var whole=new WholeRegions<>(levels,new WholeRegions.Work<List<TicketedStockLevel>>(){
                public boolean packets(List<TicketedStockLevel> world,long now){eq(Thread.currentThread(),owner);return true;}
                public void global(List<TicketedStockLevel> world,long now){eq(Thread.currentThread(),owner);}
                public void world(List<TicketedStockLevel> world,long now){
                    eq(Thread.currentThread(),owner);
                    var current=scheduler[0].view();seen.add(current.layout().splitEligibleDimensions());
                    eq(current.ownership().owner(0,-1000,-1000),RegionLayout.WHOLE);
                }
                public RegionScheduler.Placement barrier(List<TicketedStockLevel> world){
                    // The real ticket owner admits, transfers, moves and retires each player.
                    var players=ROWS.get(number[0]++);var next=new HashMap<Integer,RegionLayout.Player>();
                    for(var p:players)next.put(p.id(),p);
                    previous.forEach((id,p)->{var q=next.get(id);if(q==null||q.dim()!=p.dim())world.get(p.dim()).leave(id);});
                    for(var p:players){var old=previous.get(p.id());
                        if(old==null||old.dim()!=p.dim())world.get(p.dim()).enter(p.id(),motion(p));else world.get(p.dim()).moved(p.id(),motion(p));}
                    previous.clear();previous.putAll(next);
                    var active=new ArrayList<RegionLayout.Player>();var tickets=new ArrayList<RegionLayout.Ticket>();
                    for(int dim=0;dim<world.size();dim++){
                        var place=world.get(dim).regionPlacement(dim);active.addAll(place.players());tickets.addAll(place.tickets());
                    }
                    eq(active.size(),players.size());eq(tickets.size(),AREAS.size());
                    return new RegionScheduler.Placement(active,tickets);
                }
            });
            scheduler[0]=whole;
            for(int i=0;i<ROWS.size();i++){
                eq(whole.tick(i),true);verify(whole.view().layout(),EXPECTED.get(i));
                if(whole.view().layout().playersApart(0)&&i==4)eq(whole.view().layout().splitWorkRegions(0).size(),3);
                var expected=ROWS.get(i).stream().sorted(Comparator.comparingInt(RegionLayout.Player::id)).toList();
                eq(whole.view().players(),expected);
            }
            eq(seen,List.of(0,0,0,0,0,1,1,0));return seen;
        }
    }
    public static void main(String[] args)throws Exception{
        nativeRows();randomLayouts();
        if(!FlightRecorder.isAvailable()){
            livePolicy();
            System.out.println("split policy passed without optional JFR observations");
            System.out.println("ok");
            return;
        }
        var path=Files.createTempFile("region-split-policy",".jfr");
        try(var rec=new Recording()){
            rec.enable(TickPhaseEvent.class).withoutThreshold().withoutStackTrace();rec.start();
            var expected=livePolicy();rec.stop();rec.dump(path);
            var events=RecordingFile.readAllEvents(path).stream().filter(e->e.getEventType().getName().equals("calcite.TickPhase")).toList();
            eq(events.stream().filter(e->e.getString("phase").equals("world")).map(e->e.getInt("splitEligibleDimensions")).toList(),expected);
            eq(events.stream().filter(e->!e.getString("phase").equals("world")).allMatch(e->e.getInt("splitEligibleDimensions")==-1),true);
            System.out.println("8 native rows through ticketed owner and prior-barrier JFR split eligibility; all work remained on the owner thread");
        }finally{Files.deleteIfExists(path);}
    }
}
