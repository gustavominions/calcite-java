package calcite.runtime;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import calcite.runtime.RegionLayout.Player;
import calcite.runtime.RegionLayout.Ticket;
import static calcite.runtime.RegionLayout.near;

public final class RuntimeTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static Player p(int id,int x){return new Player(id,0,x,0,10,id+20);}
    static void topology() {
        var l=new RegionLayout();check(!l.update(List.of(),List.of()));
        check(near(0,0,0,10,0,29,-29,10));
        check(!near(0,0,0,10,0,30,-29,10));
        check(!near(0,Integer.MIN_VALUE,0,0,0,Integer.MAX_VALUE,0,0));
        var a=p(5,0);var b=p(7,58);
        check(l.update(List.of(a,b),List.of()));
        var original=l.snapshot();eq(original.owner(0,11,0),0L);
        eq(original.owner(0,10,0),1L);
        eq(original.owner(0,58,0),2L);
        check(!l.update(List.of(b,a),List.of()));
        check(l.update(List.of(a,b,p(9,29)),List.of()));
        eq(l.snapshot().regions().getFirst().players(),List.of(5,7,9));
        eq(l.snapshot().owner(0,10000,10000),1L);
        check(l.update(List.of(b,a),List.of()));
        eq(l.snapshot().regionOfPlayer(7),3L);
        eq(l.snapshot().regions().getLast().parent(),1L);
        check(l.update(List.of(p(5,40),b),List.of()));
        check(!l.update(List.of(p(5,41),b),List.of()));
        check(l.update(List.of(new Player(5,1,41,0,10,0),b),List.of()));
        eq(l.snapshot().regionOfPlayer(5),1L);
        eq(l.snapshot().regionOfPlayer(7),4L);
        eq(original.regionOfPlayer(7),2L);
        var t=new Ticket(0,50,0,1);
        var t0=new Ticket(0,50,0,-1);
        eq(RegionLayout.normalize(List.of(t,t0)),List.of(t));
        var ticketLayout=new RegionLayout();
        ticketLayout.update(List.of(new Player(5,0,0,0,4,0)),List.of(t));
        eq(ticketLayout.snapshot().owner(0,50,0),2L);
        ticketLayout.update(List.of(new Player(5,0,36,0,4,0)),List.of(t));
        eq(ticketLayout.snapshot().regionOfTicket(0,50,0),1L);
        ticketLayout.update(List.of(new Player(5,0,35,0,4,0)),List.of(t));
        eq(ticketLayout.snapshot().regionOfTicket(0,50,0),3L);
    }
    // Independent quadratic closure for the 40 seeded clouds from upstream test/layout.calx.
    static void oracleGrid(){
        long seed=12345;
        for(int round=0;round<40;round++){
            var ps=new ArrayList<Player>();int n=2+3*round, bound=8+round*6;
            int[] labels=new int[n];
            for(int i=0;i<n;i++){
                seed=seed*6364136223846793005L+1442695040888963407L;
                int x=(int)((seed>>>33)%(bound*2+1))-bound;
                seed=seed*6364136223846793005L+1442695040888963407L;
                int z=(int)((seed>>>33)%(bound*2+1))-bound;
                seed=seed*6364136223846793005L+1442695040888963407L;
                int sim=2+(int)((seed>>>33)%31);
                ps.add(new Player(i+1,(int)((seed>>>40)%2),x,z,sim,i+50));labels[i]=i;
            }
            for(int i=0;i<n;i++)for(int j=0;j<i;j++){
                var a=ps.get(i);var b=ps.get(j);
                int reach=a.simulation()+b.simulation()+9;
                if(a.dim()!=b.dim() || Math.abs(a.x()-b.x())>reach || Math.abs(a.z()-b.z())>reach)continue;
                int src=labels[i],dst=labels[j];for(int k=0;k<n;k++)if(labels[k]==src)labels[k]=dst;
            }
            Collections.reverse(ps);
            var layout=new RegionLayout();layout.update(ps,List.of());var s=layout.snapshot();
            for(int i=0;i<n;i++)for(int j=0;j<i;j++)
                check((labels[i]==labels[j])==(s.regionOfPlayer(i+1)==s.regionOfPlayer(j+1)));
            for(var r:s.regions())for(int i=0;i<r.players().size();i++)eq(r.slots().get(i),r.players().get(i)+49);
        }
    }
    static List<String> replay(int threads){
        var events=new ArrayList<String>();int[] tick={0};
        var far=new RegionScheduler.Placement(List.of(p(5,0),p(7,60)),List.of());
        var merged=new RegionScheduler.Placement(List.of(p(5,0),p(7,20)),List.of());
        var log=new TreeMap<Long,List<String>>();
        try(var scheduler=new RegionScheduler<String>(threads)){
            var work=new RegionScheduler.Work<String>(){
                public void packets(RegionScheduler.Turn<String> t){
                    t.escalate(3-t.actor(),"cmd"+t.actor());
                    var notes=new ArrayList<String>();
                    for(var mail=t.nextMail();mail.isPresent();mail=t.nextMail())notes.add(mail.orElseThrow().note());
                    if(!notes.isEmpty())synchronized(log){log.put(t.actor(),List.copyOf(notes));}
                    if(tick[0]==1){t.send(2,"A"+t.actor());t.send(2,"B"+t.actor());}
                }
                public void global(List<RegionScheduler.Escalation<String>> es,RegionLayout.Snapshot l){
                    events.add(es.stream().map(RegionScheduler.Escalation::note).toList().toString());
                }
                public void world(RegionScheduler.Turn<String> t){if(tick[0]==1)t.send(2,"W"+t.actor());}
                public RegionScheduler.Placement barrier(){return tick[0]==0?far:merged;}
            };
            for(tick[0]=0;tick[0]<3;tick[0]++)scheduler.tick(work);
        }
        eq(log.get(1L),List.of("A0","B0","W0","A1","B1","W1","A2","B2","W2"));
        eq(events.get(1),"[cmd2, cmd1, cmd0]");return events;
    }
    static void interruptedPhase() throws Exception {
        var entered=new CountDownLatch(1);
        var returned=new CountDownLatch(1);
        var release=new Semaphore(0);
        var outcome=new AtomicReference<Throwable>();
        var far=new RegionScheduler.Placement(List.of(p(5,0),p(7,60)),List.of());
        try(var scheduler=new RegionScheduler<Void>(2)){
            var work=new RegionScheduler.Work<Void>(){
                public void packets(RegionScheduler.Turn<Void> t){}
                public void global(List<RegionScheduler.Escalation<Void>> commands,RegionLayout.Snapshot layout){}
                public void world(RegionScheduler.Turn<Void> t){
                    if(t.actor()!=1)return;
                    entered.countDown();
                    release.acquireUninterruptibly();
                }
                public RegionScheduler.Placement barrier(){
                    if(entered.getCount()==0)throw new AssertionError("published an interrupted tick");
                    return far;
                }
            };
            scheduler.tick(work);
            Thread coordinator=Thread.ofPlatform().start(()->{
                try{scheduler.tick(work);}
                catch(Throwable ex){if(Thread.currentThread().isInterrupted())outcome.set(ex);}
                finally{returned.countDown();}
            });
            try{
                check(entered.await(5,TimeUnit.SECONDS));
                coordinator.interrupt();
                check(!returned.await(200,TimeUnit.MILLISECONDS));
            }finally{
                release.release();
                coordinator.join(5000);
            }
            check(!coordinator.isAlive());
            check(outcome.get() instanceof IllegalStateException ex && ex.getCause() instanceof InterruptedException);
        }
    }
    static void rateAndLife() throws Exception {
        var r=new TickRate();eq(r.nanos(),50_000_000L);
        r.setRate(Float.NaN);eq(r.nanos(),1_000_000_000L);
        r.setFrozen(true);r.tick();check(!r.runs());check(r.step(2));
        r.tick();check(r.runs());r.tick();check(r.runs());r.tick();check(!r.runs());
        check(!r.sprint(2));r.tick();
        eq(r.sprintTick(100),TickRate.Sprinting.NOW);r.endTickWork(5_000_100);
        eq(r.sprintTick(1000),TickRate.Sprinting.NOW);r.endTickWork(5_001_000);
        eq(r.sprintTick(9000000),TickRate.Sprinting.DONE);
        eq(r.finishSprint(),new TickRate.Report(200,"5.00"));check(r.frozen());
        var called=new CountDownLatch(3);var n=new AtomicInteger();
        var loop=new TickLoop(new TickRate(),ignored->{int i=n.incrementAndGet();called.countDown();return i%2==1;});
        loop.start();check(called.await(3,TimeUnit.SECONDS));loop.close();
        eq(loop.completedTicks(),(n.get()+1L)/2);check(loop.failure().isEmpty());
        var crashed=new TickLoop(new TickRate(),ignored->{throw new ArithmeticException("boom");});
        crashed.start();crashed.awaitStopped();eq(crashed.completedTicks(),0L);check(crashed.failure().orElseThrow() instanceof ArithmeticException);
        crashed.close();new TickLoop(new TickRate(),t->false).close();
    }
    public static void main(String[] args) throws Exception{
        topology();oracleGrid();eq(replay(1),replay(4));interruptedPhase();rateAndLife();
        System.out.println("Runtime: layout/owner vectors, 40 seeded oracle clouds, deterministic phase replay and lifecycle passed");
    }
}
