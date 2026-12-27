package calcite.game;

import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Native test/levels.calx::near_levels and the real four distance owners. */
public final class NearChunkLevelsTest {
    static long key(int x,int z) { return ChunkDistanceManager.chunk(x,z); }
    static void check(boolean ok,String label) { if(!ok)throw new AssertionError(label); }
    static void eq(int value,int expected) { if(value!=expected)throw new AssertionError(value+" != "+expected); }

    private static void nativeFixture() {
        var n=new NearChunkLevels();
        long home=key(5,5),far=key(133,5),outside=key(5,133),edge=key(-1875066,1875066);
        eq(n.get(home),-1);
        n.set(home,31);n.set(far,32);n.set(edge,7);
        eq(n.get(home),31);eq(n.get(far),-2);eq(n.get(outside),-2);eq(n.get(edge),7);
        n.remove(home);eq(n.get(home),-2);eq(n.get(far),-2);
        n.set(far,33);eq(n.get(far),33);eq(n.get(home),-1);eq(n.get(key(6,5)),-1);
        n.set(far,9000);eq(n.get(far),-2);n.remove(far);
        eq(n.get(far),-1);eq(n.get(edge),7);
        var seeded=new NearChunkLevels();var map=new HashMap<Long,Integer>();
        long seed=77,cacheHits=0;
        for(int step=0;step<200000;step++) {
            seed=seed*6364136223846793005L+1442695040888963407L;
            int x=(int)((seed>>>33)%300)-150,z=(int)((seed>>>13)%300)-150;
            long k=key(x,z);
            if((seed>>>60)<5) {map.remove(k);seeded.remove(k);}
            else {int level=(int)((seed>>>50)%46);map.put(k,level);seeded.set(k,level);}
            long probe=key((int)((seed>>>23)%300)-150,(int)((seed>>>3)%300)-150);
            for(long pos:new long[]{k,probe}) {
                int got=seeded.get(pos),want=map.getOrDefault(pos,-1);
                if(got!=-2) {eq(got,want);cacheHits++;}
            }
        }
        check(map.size()>1000&&cacheHits>1000&&cacheHits<400000,"native collision fixture actually exercised");
        for(var e:map.entrySet()) {int got=seeded.get(e.getKey());if(got!=-2)eq(got,e.getValue());}
        // No accidental tag aliases over sign boundaries or the high stored level bit.
        var corners=new NearChunkLevels();
        corners.set(key(Integer.MIN_VALUE,Integer.MAX_VALUE),8190);
        corners.set(key(0,-1),0); // same low seven bits, distinct tag
        eq(corners.get(key(Integer.MIN_VALUE,Integer.MAX_VALUE)),8190);eq(corners.get(key(0,-1)),-2);
        corners.remove(key(Integer.MIN_VALUE,Integer.MAX_VALUE));
        eq(corners.get(key(0,-1)),-2);corners.set(key(0,-1),0);eq(corners.get(key(0,-1)),0);
        System.out.println("native NearLevels 200000 steps / 400000 probes, signed tags and max level passed; cached reads "+cacheHits);
    }

    private static int checkMap(Map<Long,Long> table,java.util.function.LongToIntFunction read,int absent,List<Long> anchors,StringBuilder trace) {
        int checks=0;
        for(var row:table.entrySet()) {
            int value=read.applyAsInt(row.getKey());eq(value,row.getValue().intValue());
            trace.append(row.getKey()).append(':').append(value).append(';');checks++;
        }
        for(long anchor:anchors) {
            int x=(int)anchor,z=(int)(anchor>>32);
            for(int dx=-36;dx<=36;dx+=3)for(int dz=-36;dz<=36;dz+=3) {
                long k=key(x+dx,z+dz);
                int value=read.applyAsInt(k);
                eq(value,table.getOrDefault(k,(long)absent).intValue());checks++;
            }
        }
        return checks;
    }
    private static int snapshot(ChunkDistanceManager m,List<Long> anchors,StringBuilder trace) {
        var holderLevels=new HashMap<Long,Long>();
        int checks=0;
        for(long k:m.activeChunks()) {
            var h=m.holder(k);trace.append(k).append(':').append(h.serial()).append(':').append(h.level()).append(';');
            if(h.level()<=ChunkDistanceManager.MAX_LOADED)holderLevels.put(k,(long)h.level());
            eq(m.loadingLevel(k),Math.min(45,h.level()));checks++;
        }
        for(long k:m.pendingChunks()) {eq(m.loadingLevel(k),45);checks++;}
        for(long anchor:anchors) {
            int x=(int)anchor,z=(int)(anchor>>32);
            for(int dx=-20;dx<=20;dx+=2)for(int dz=-20;dz<=20;dz+=2) {
                long k=key(x+dx,z+dz);
                eq(m.loadingLevel(k),holderLevels.getOrDefault(k,45L).intValue());checks++;
            }
        }
        checks+=checkMap(m.simulationLevels(),m::simulationLevel,33,anchors,trace);
        for(long k:m.spawnLevels().keySet()) {
            int level=m.spawnLevels().get(k).intValue();
            var expected=level<=5?ChunkDistanceManager.Proximity.YES:ChunkDistanceManager.Proximity.CHECK;
            check(m.nearby(k)==expected,"natural radius cache");checks++;
        }
        for(long anchor:anchors) {
            int x=(int)anchor,z=(int)(anchor>>32);
            for(int dx=-10;dx<=10;dx+=2)for(int dz=-10;dz<=10;dz+=2) {
                long k=key(x+dx,z+dz);
                int level=m.spawnLevels().getOrDefault(k,10L).intValue();
                var expected=level<=5?ChunkDistanceManager.Proximity.YES:
                        level<=8?ChunkDistanceManager.Proximity.CHECK:ChunkDistanceManager.Proximity.NO;
                check(m.nearby(k)==expected,"natural radius probe");checks++;
            }
        }
        checks+=checkMap(m.playerLevels(),m::playerDistance,34,anchors,trace);
        trace.append(m.spawnCandidates()).append(m.droppingChunks()).append(m.pendingChunks()).append(m.waitingChunks()).append(m.blockDemandOrder()).append('\n');
        return checks;
    }

    private static Object field(Object owner,String name)throws ReflectiveOperationException {
        var field=owner.getClass().getDeclaredField(name);
        field.setAccessible(true);return field.get(owner);
    }
    private static void cacheStorage(ChunkDistanceManager m,boolean allocated)throws ReflectiveOperationException {
        for(String owner:List.of("holders","simulated","natural","playerLevels")) {
            var near=field(field(m,owner),"near");
            check((field(near,"slots")!=null)==allocated,owner+" cache storage lifetime");
        }
    }

    private static void ownerFixture(boolean cacheChecks) throws Exception {
        var m=new ChunkDistanceManager();
        long a=key(-1200,804),b=key(-1072,804),c=key(-1072,932);
        var anchors=List.of(a,b,c,key(1200,804));var trace=new StringBuilder();
        var type=ChunkTickets.Type.FORCED;var ticket=new ChunkTickets.Ticket(type,44);
        check(m.addTicket(a,ticket)&&m.addTicket(b,ticket),"force two colliding slots");
        m.addPlayer(a,1);m.addPlayer(b,2);m.update();
        int checks=snapshot(m,anchors,trace);
        if(cacheChecks)cacheStorage(m,true);
        long serialA=m.holder(a).serial(),serialB=m.holder(b).serial();
        m.removeTicket(a,type,44);m.removePlayer(a,1);m.update();checks+=snapshot(m,anchors,trace);
        check(m.dropUnloaded().contains(a),"owner moved to pending");checks+=snapshot(m,anchors,trace);
        m.addTicket(a,ticket);m.addPlayer(c,1);m.update();
        check(m.holder(a).serial()==serialA&&m.holder(b).serial()==serialB,"holder identity retained");
        while(m.unload()){} checks+=snapshot(m,anchors,trace);
        m.removePlayer(b,2);m.removeTicket(b,type,44);m.update();
        checks+=snapshot(m,anchors,trace);m.dropUnloaded();while(m.unload()){}
        m.removePlayer(c,1);m.removeTicket(a,type,44);m.update();m.dropUnloaded();while(m.unload()){}
        checks+=snapshot(m,anchors,trace);
        check(m.activeChunks().isEmpty()&&m.pendingChunks().isEmpty()&&m.spawnCount()==0,"idle owner drained");
        if(cacheChecks)cacheStorage(m,false);
        m.addPlayer(b,3);m.addTicket(b,ticket);m.update();checks+=snapshot(m,anchors,trace);
        if(cacheChecks)cacheStorage(m,true);
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        check(checks==91091&&sha.equals("f44d5cd2adbaa85615f212a3c8feb037788f5b951796a5a0f0ea64f03e807443"),
                "ordered pre-cache owner trace must remain identical");
        System.out.println("production four distance owners: "+checks+" checks, trace sha256 "+sha);
    }

    public static void main(String[] args)throws Exception {
        if(args.length==0)nativeFixture();
        ownerFixture(args.length==0);
    }
}
