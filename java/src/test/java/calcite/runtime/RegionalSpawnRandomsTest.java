package calcite.runtime;

import calcite.world.WorldgenRandom.Legacy;
import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Native spawn-only lazy random streams, not split-entity parent forks. */
public final class RegionalSpawnRandomsTest {
    private static final long GOLDEN=0x9e3779b97f4a7c15L;
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void rejected(Runnable action){try{action.run();throw new AssertionError("invalid loan accepted");}catch(IllegalStateException expected){}}
    private static RegionLayout.Player at(int id,int x){return new RegionLayout.Player(id,0,x,0,4,id);}
    private static final List<RegionLayout.Ticket> TICKETS=List.of(new RegionLayout.Ticket(0,300,0,1));
    private record Draw(Legacy.State state,String values){}
    private static Draw take(Legacy rng){
        var out=new StringBuilder();for(int i=1;i<=14;i++)out.append(rng.nextInt(i*21)).append(',');
        out.append(Long.toHexString(Double.doubleToRawLongBits(rng.nextGaussian()))).append(',');
        return new Draw(rng.snapshot(),out.toString());
    }
    private static String scenario(int threads)throws Exception{
        var layout=new RegionLayout();var streams=new RegionalSpawnRandoms(0);var base=new Legacy(0x15931661L);
        var oracle=new HashMap<Long,Random>();var sha=MessageDigest.getInstance("SHA-256");
        try(var workers=Executors.newFixedThreadPool(threads)){
            for(int step=0;step<9;step++){
                // Together beside a remote ticket, apart, third player split, merge, inactive,
                // again apart with surviving ID, no players. Ticket-only slot is born with layout
                // but its RNG is lazy until first actual work.
                var players=switch(step){
                    case 0,6->List.of(at(1,0),at(2,1),at(3,2));
                    case 1,2,5,7->List.of(at(1,0),at(2,100),at(3,1));
                    case 3,4->List.of(at(1,0),at(2,100),at(3,-100));
                    default->List.<RegionLayout.Player>of();
                };
                layout.update(players,TICKETS);streams.relayout(layout.snapshot());
                var ids=streams.ids();if(!layout.snapshot().playersApart(0)){eq(ids,List.of());oracle.clear();}
                else {
                    eq(ids.getFirst(),RegionLayout.GLOBAL);eq(ids.subList(1,ids.size()),layout.snapshot().regionsIn(0));oracle.keySet().retainAll(ids);
                }
                base.nextInt();var state=base.snapshot();var loans=new ArrayList<RegionalSpawnRandoms.Loan>();
                var tasks=new ArrayList<Callable<Draw>>();var expected=new ArrayList<String>();
                for(long id:ids){
                    if(step==1&&id==layout.snapshot().regionOfTicket(0,300,0))continue;
                    var prior=streams.retained(id);var loan=streams.lend(id,base);loans.add(loan);
                    if(prior.isPresent())eq(loan.initial(),prior.get());
                    else{
                        long seed=mix(state.seed()^(id*GOLDEN));
                        eq(loan.initial().seed(),(seed^0x5deece66dL)&((1L<<48)-1));eq(loan.initial().hasGaussian(),false);
                        oracle.put(id,new Random(seed));
                    }
                    rejected(()->streams.lend(id,base));
                    var ref=oracle.get(id);var out=new StringBuilder();for(int i=1;i<=14;i++)out.append(ref.nextInt(i*21)).append(',');
                    out.append(Long.toHexString(Double.doubleToRawLongBits(ref.nextGaussian()))).append(',');expected.add(out.toString());
                    tasks.add(()->take(loan.openRandom()));
                }
                if(!loans.isEmpty())rejected(()->streams.relayout(layout.snapshot()));
                var results=workers.invokeAll(tasks);var draws=new ArrayList<Draw>();
                for(int i=0;i<results.size();i++){
                    var draw=results.get(i).get();draws.add(draw);eq(draw.values(),expected.get(i));
                    sha.update((step+":"+loans.get(i).id()+":"+draw.values()+":"+draw.state()+"\n").getBytes(StandardCharsets.US_ASCII));
                }
                // Completion/return order is not scheduling order and does not change independent streams.
                for(int i=loans.size()-1;i>=0;i--){var loan=loans.get(i);streams.giveBack(loan,draws.get(i).state());rejected(()->streams.giveBack(loan,loan.initial()));}
                eq(base.snapshot(),state);
                if(!ids.isEmpty()){
                    long id=ids.getFirst();var old=streams.retained(id).orElseThrow();var cancel=streams.lend(id,base);
                    cancel.openRandom().nextLong();streams.cancel(cancel);eq(streams.retained(id).orElseThrow(),old);
                    rejected(()->streams.cancel(cancel));
                    eq(workers.submit(()->{try{streams.lend(id,base);return false;}catch(IllegalStateException wanted){return true;}}).get(),true);
                }
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }
    public static void main(String[] args)throws Exception{
        var one=scenario(1);var four=scenario(4);eq(one,four);eq(one,"4aa9fb59c9737a472f12a64e7d438a06b709cad1651967ff9daa4ee40d09a1f5");
        System.out.println("nine barrier layouts, independent 1/4-worker random streams and Gaussian carries, SHA-256 "+one);
    }
}
