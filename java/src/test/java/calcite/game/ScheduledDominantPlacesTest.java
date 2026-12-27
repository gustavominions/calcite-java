package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Native world/ticks.calx::ChunkTicks membership, including the live whole owner. */
public final class ScheduledDominantPlacesTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Object field(Object owner,String name)throws ReflectiveOperationException{
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    private static Object container(ScheduledBlockTicks q)throws ReflectiveOperationException{
        return ((ArrayList<?>)field(field(q,"containers"),"values")).getFirst();
    }

    private static void lifetime()throws Exception{
        var q=new ScheduledBlockTicks();var c=new ChunkPos(-1200,804);
        var tickAt=new BlockPos(c.x()*16,64,c.z()*16);
        q.register(c,List.of(new Saved(3,tickAt,5,0)));
        Object body=container(q);
        check(field(body,"places")==null&&field(body,"dominant")==null,"parked unindexed");
        check(q.has(3,tickAt),"saved member");
        q.schedule(new Tick(4,tickAt,2,0,0));
        check(field(body,"dominant")==null&&field(body,"places")!=null,"pending excludes dominant");
        q.unpack(c,0);
        eq(q.collect(5,10,Set.of(c)).size(),2);
        for(int i=0;i<17;i++)q.schedule(new Tick(3,new BlockPos(tickAt.x(),16*i-128,tickAt.z()),10,0,i));
        Object domain=field(body,"dominant");
        check(domain!=null,"ordinary stock kind uses dominant storage");
        eq(((ArrayList<?>)field(domain,"sections")).size(),17);
        eq(q.collect(10,30,Set.of(c)).size(),17);
        check(field(body,"dominant")==null,"17 sections clear after final poll");
        q.schedule(new Tick(6,tickAt,12,0,0));
        check(field(body,"dominant")!=null,"next kind admitted");
        q.clearArea(tickAt,tickAt);
        check(!q.has(6,tickAt),"area clear removed bit");
        q.schedule(new Tick(6,tickAt,13,0,1));
        check(q.has(6,tickAt),"cleared position reusable");
        eq(q.collect(13,1,Set.of(c)).size(),1);
        check(field(body,"dominant")!=null,"small domain remains");
        q.schedule(new Tick(-1,tickAt,14,0,2));
        q.schedule(new Tick(-1,tickAt,15,0,3));
        eq(q.count(c),1);check(q.has(-1,tickAt),"raw sentinel fallback");
        eq(q.collect(15,1,Set.of(c)).size(),1);check(!q.has(-1,tickAt),"raw sentinel released");
        System.out.println("parked saved, 17-section retirement, clear/reuse, small-domain retention, raw sentinel passed");
    }

    private static String trace()throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        var q=new ScheduledBlockTicks();var c=new ChunkPos(-65,63);
        q.register(c);
        int x0=c.x()*16,z0=c.z()*16;
        var mirror=new HashMap<Integer,Set<BlockPos>>();
        mirror.put(3,new HashSet<>());mirror.put(4,new HashSet<>());
        long order=0,checks=0;
        for(int sy:new int[]{-17,-16,4,256}) {
            for(int i=0;i<4096;i++){
                var p=new BlockPos(x0+(i&15),sy*16+(i>>>8),z0+((i>>>4)&15));
                long trigger=12+(i%7);
                int priority=i%5-2;
                var t=new Tick(3,p,trigger,priority,(order++)/4);
                check(q.schedule(t),"held ordinary target");
                mirror.get(3).add(p);
                q.schedule(new Tick(3,p,0,-3,999999)); // duplicate may not replace
                if(i%8==0){q.schedule(new Tick(4,p,trigger,priority,(order++)/4));mirror.get(4).add(p);}
                check(q.has(3,p)&&q.has(4,p)==(i%8==0),"dominant and full-key lookup");checks+=2;
            }
        }
        check(q.count()==18432,"4 whole signed/high sections plus mixed kinds");
        // Verify exact native heap-order stable sort, including equal subTickOrder.
        var want=new ArrayList<>(q.scheduled(c));want.sort(Comparator.comparingLong(Tick::order));
        eq(q.save(c,0).orElseThrow(),want.stream().map(t->t.save(0)).toList());
        update(digest,want);
        var low=new BlockPos(x0,-272,z0);var high=new BlockPos(x0+15,-257,z0+15);
        q.clearArea(low,high);
        for(var p:new ArrayList<>(mirror.get(3)))if(p.y()>=low.y()&&p.y()<=high.y()){
            mirror.get(3).remove(p);mirror.get(4).remove(p);
            check(!q.has(3,p)&&!q.has(4,p),"cleared signed section");checks+=2;
        }
        // All callbacks emitted through real bounded collection; each freed bit
        // is checked at the point the tick leaves the scheduler.
        while(q.count()>0){
            var turns=q.collect(20,127,Set.of(c));
            check(!turns.isEmpty(),"drain must progress");
            update(digest,turns);
            for(var o:turns){
                Tick t=o.tick();check(mirror.get(t.kind()).remove(t.position()),"duplicate/foreign callback");
                check(!q.has(t.kind(),t.position()),"drained membership gone");checks++;
            }
        }
        check(mirror.values().stream().allMatch(Set::isEmpty),"all remaining work drained");
        eq(q.nextTicks(),List.of());
        // Reuse a bit after polling; increasing order exercises direct pack path.
        for(int i=0;i<64;i++)q.schedule(new Tick(3,new BlockPos(x0+(i&15),0,z0+(i>>>4)),32,0,i));
        var saved=q.save(c,0).orElseThrow();
        eq(saved,q.scheduled(c).stream().map(t->t.save(0)).toList());
        update(digest,saved);update(digest,q.collect(32,64,Set.of(c)));
        String result=HexFormat.of().formatHex(digest.digest());
        check(checks==54784&&result.equals("049995fa04840085604953422ec1c6975402536de6476f57c626c5ee55f91943"),
                "pre-bitset ordered scheduler trace changed");
        System.out.println("dominant production scheduler: "+checks+" member checks, ordered trace "+result);
        return result;
    }
    private static void update(MessageDigest d,List<?> rows){
        for(var r:rows)d.update((r.toString()+"\n").getBytes(StandardCharsets.UTF_8));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0)lifetime();
        trace();
    }
}
