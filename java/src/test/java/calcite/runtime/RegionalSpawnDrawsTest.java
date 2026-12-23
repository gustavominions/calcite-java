package calcite.runtime;

import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Independent source formulas for D2575 MobMaking entity IDs, seeds and insecure UUID. */
public final class RegionalSpawnDrawsTest {
    private static final long GOLDEN=-7046029254386353131L;
    private static long mix(long z){z=(z^(z>>>30))*-4658895280553007687L;z=(z^(z>>>27))*-7723592293110705685L;return z^(z>>>31);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void rejected(Runnable r){try{r.run();throw new AssertionError("accepted invalid draw operation");}catch(IllegalStateException expected){}}
    private static RegionLayout.Player at(int id,int x){return new RegionLayout.Player(id,0,x,0,4,id);}
    private static final List<RegionLayout.Ticket> TICKETS=List.of(new RegionLayout.Ticket(0,300,0,1));
    private static long advance(long next,long now){return (next==0?now+1:next)+GOLDEN;}
    private record Result(List<RegionalSpawnDraws.Identity> identities,RegionalSpawnDraws.Receipt receipt){}
    private static String trace(int workers,Long fixed)throws Exception{
        var layout=new RegionLayout();var draws=new RegionalSpawnDraws(0);var base=new RegionCounters.Seeds(fixed,0);
        Map<Long,Long> oracle=new HashMap<>();long global=0;int last=100;
        var sha=MessageDigest.getInstance("SHA-256");var idsUsed=new HashSet<Integer>();int count=0;
        try(var pool=Executors.newFixedThreadPool(workers)){
            for(int tick=0;tick<30;tick++){
                int step=tick%10;long now=10000L+tick*50;
                var players=switch(step){
                    case 0,7->List.of(at(1,0),at(2,1),at(3,2));
                    case 1,2,5,6,8->List.of(at(1,0),at(2,100),at(3,1));
                    case 3,4->List.of(at(1,0),at(2,100),at(3,-100));
                    default->List.<RegionLayout.Player>of();
                };
                layout.update(players,TICKETS);draws.relayout(layout.snapshot());var ids=draws.ids();
                if(ids.isEmpty()){oracle.clear();continue;}
                eq(ids.getFirst(),RegionLayout.GLOBAL);oracle.keySet().retainAll(ids);
                var active=new ArrayList<Long>();for(int i=0;i<ids.size();i++)if((tick+i)%3!=0)active.add(ids.get(i));
                boolean unseeded=active.stream().anyMatch(id->!oracle.containsKey(id));
                if(unseeded&&fixed==null)global=advance(global,now);
                var seedBase=global;int before=last,max=last;
                try(var batch=draws.begin(active,last,base,now)){
                    eq(base.snapshot().next(),global);rejected(()->draws.relayout(layout.snapshot()));
                    var tasks=new ArrayList<Callable<Result>>();
                    for(var slot:batch.slots()){
                        int n=(int)((slot.actor()+tick)%6);
                        tasks.add(()->{var out=new ArrayList<RegionalSpawnDraws.Identity>();for(int i=0;i<n;i++)out.add(slot.take());return new Result(out,slot.finish());});
                    }
                    var results=pool.invokeAll(tasks);
                    var slots=batch.slots();
                    for(int k=0;k<slots.size();k++){
                        var slot=slots.get(k);var result=results.get(k).get();long id=slot.actor(),next=oracle.getOrDefault(id,mix(seedBase^(id*GOLDEN)));
                        int start=before+1+ids.indexOf(id);
                        for(int i=0;i<result.identities.size();i++){
                            var identity=result.identities.get(i);int entity=start+i*ids.size();
                            long seed;if(fixed==null){next=advance(next,now);seed=mix(next);}else seed=mix(fixed^entity);
                            var random=new Random(seed);var uuid=new UUID((random.nextLong()&-61441L)|16384L,(random.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
                            eq(identity.entity(),entity);eq(identity.seed(),seed);eq(identity.uuid(),uuid);eq(identity.uuid().version(),4);eq(identity.uuid().variant(),2);
                            eq(calcite.world.WorldgenRandom.Legacy.fromState(identity.afterUuid()).nextInt(),random.nextInt());
                            if(!idsUsed.add(entity))throw new AssertionError("duplicate network ID");
                            max=Math.max(max,entity);count++;
                            sha.update((tick+":"+id+":"+identity+"\n").getBytes(StandardCharsets.US_ASCII));
                        }
                        oracle.put(id,next);
                    }
                    for(int k=results.size()-1;k>=0;k--){var receipt=results.get(k).get().receipt;batch.giveBack(receipt);rejected(()->batch.giveBack(receipt));}
                    last=batch.finish();eq(last,max);
                    for(long id:active)eq(draws.retained(id).orElseThrow().next(),oracle.get(id));
                }
                // Ordinary level work takes the next ID after the highest regional stride.
                if(!idsUsed.add(++last))throw new AssertionError("ordinary entity ID collided");
            }
        }
        return count+" draws "+HexFormat.of().formatHex(sha.digest());
    }
    public static void main(String[] args)throws Exception{
        for(Long fixed:new Long[]{null,0x1341558L}){
            String a=trace(1,fixed),b=trace(4,fixed);eq(a,b);
            eq(a,fixed==null?"152 draws 75da201630f65886febcc88edae1060979c63669b04103488c6c122907f89d97":"152 draws cbfca25014ec983dd9c1a7c6087cce76fd054685ace603907cf8639d0b1c751c");System.out.println("base="+fixed+" "+a);
        }
        var layout=new RegionLayout();layout.update(List.of(at(1,0),at(2,100)),TICKETS);
        var draws=new RegionalSpawnDraws(0);draws.relayout(layout.snapshot());
        var base=new RegionCounters.Seeds(null,0);
        try(var batch=draws.begin(List.of(RegionLayout.GLOBAL),Integer.MAX_VALUE,base,0)){
            rejected(()->batch.slot(RegionLayout.GLOBAL).take());rejected(batch::finish);
        }
        rejected(()->draws.begin(List.of(RegionLayout.GLOBAL),0,base,0));
    }
}
