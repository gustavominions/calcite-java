package calcite.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class RegionBarrierTest {
    private static void eq(Object got,Object want){
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }

    private record Item(int id,int x){}
    private static final class Bodies implements RegionActors.Contents<Item> {
        final ArrayList<Item> here=new ArrayList<>();
        final List<String> trace;
        final CountDownLatch inAdopt,release;
        Bodies(List<String> trace,CountDownLatch inAdopt,CountDownLatch release){
            this.trace=trace;this.inAdopt=inAdopt;this.release=release;
        }
        public List<RegionActors.Handoff<Item>> strays(long me,RegionLayout.Snapshot owners){
            trace.add("extract "+me);
            var moves=new ArrayList<RegionActors.Handoff<Item>>();
            var it=here.iterator();
            while(it.hasNext()){
                var item=it.next();
                long to=owners.owner(0,item.x,0);
                if(to!=me){moves.add(new RegionActors.Handoff<>(to,item));it.remove();}
            }
            return moves;
        }
        public void adopt(Item item,long from){
            trace.add("adopt "+from+" "+item.id);
            if(from==2&&item.id==20){
                inAdopt.countDown();
                await(release);
            }
            here.add(item);
        }
    }

    private static void await(CountDownLatch latch){
        try{
            if(!latch.await(10,TimeUnit.SECONDS))throw new AssertionError("barrier timed out");
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static RegionLayout.Player at(int id,int x){return new RegionLayout.Player(id,0,x,0,4,id);}

    // pinned Regions.barrier callback trace
    private static final String NATIVE="""
        extract 0
        extract 0
        extract 1
        extract 2
        extract 3
        adopt 0 10
        adopt 0 20
        adopt 0 30
        extract 0
        extract 1
        extract 3
        extract 4
        extract 2
        adopt 0 40
        adopt 2 20
        adopt 3 30
        owner 4
        item 40
        item 20
        item 30
        """;

    private static String replay(int workers) throws InterruptedException {
        var trace=new ArrayList<String>();
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var problem=new AtomicReference<Throwable>();
        var first=new RegionScheduler.Placement(List.of(at(1,0),at(2,100),at(3,200)),List.of());
        var second=new RegionScheduler.Placement(List.of(at(1,0),at(3,200),at(4,400)),List.of());
        int[] t={0};
        try(var regions=new RegionActors<Bodies,Item,Void>(workers,()->new Bodies(trace,entered,release))){
            var work=new RegionActors.Work<Bodies,Item,Void>(){
                public void packets(RegionActors.Actor<Bodies,Item,Void> actor){
                    long id=actor.id();var body=actor.contents();
                    if(t[0]==2&&id==0)body.here.addAll(List.of(new Item(10,0),new Item(20,100),new Item(30,200),new Item(40,1000)));
                    if(t[0]==3&&(id==0||id==2||id==3))body.here.set(0,new Item(body.here.getFirst().id,400));
                    if(t[0]==4&&id==4){
                        trace.add("owner "+actor.ownership().owner(0,400,0));
                        for(var item:body.here)trace.add("item "+item.id);
                    }
                }
                public void global(List<RegionScheduler.Escalation<Void>> commands,RegionLayout.Snapshot ownership){}
                public void world(RegionActors.Actor<Bodies,Item,Void> actor){}
                public RegionScheduler.Placement barrier(){
                    return switch(t[0]){
                        case 0,1 -> RegionScheduler.Placement.empty();
                        case 2 -> first;
                        default -> second;
                    };
                }
            };
            for(;t[0]<3;t[0]++)regions.tick(work);
            var old=regions.layout();
            var barrier=Thread.ofPlatform().start(()->{
                try{regions.tick(work);}catch(Throwable e){problem.set(e);}
            });
            try{
                await(entered);
                if(regions.layout()!=old)throw new AssertionError("published replacement before the barrier finished adopting");
                eq(regions.layout().owner(0,100,0),2L);
            }finally{
                release.countDown();
                barrier.join(10_000);
            }
            if(barrier.isAlive())throw new AssertionError("coordinator did not finish");
            if(problem.get()!=null)throw new AssertionError(problem.get());
            eq(regions.layout().owner(0,400,0),4L);
            eq(regions.layout().regionOfPlayer(2),0L);
            eq(old.owner(0,100,0),2L);
            t[0]++;
            regions.tick(work);
        }
        return String.join("\n",trace)+"\n";
    }

    public static void main(String[] args) throws Exception {
        eq(replay(1),NATIVE);
        var trace=replay(4);
        eq(trace,NATIVE);
        if(args.length==1&&args[0].equals("--trace"))System.out.print(trace);
    }
}
