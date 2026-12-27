package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import java.util.*;

public final class ScheduledContainerIndexTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static Object field(Object owner,String name)throws ReflectiveOperationException {
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    private static Object index(ScheduledBlockTicks owner)throws ReflectiveOperationException{
        return field(owner,"containers");
    }
    private static Saved row(ChunkPos chunk,int n){
        return new Saved(n,new BlockPos(chunk.x()*16,64,chunk.z()*16),5,0);
    }

    private static void idleRelocated()throws Exception{
        // Source test world/ticks.calx::idle_ticks_release_only_the_container_index.
        var q=new ScheduledBlockTicks();
        var home=new ChunkPos(0,0);var far=new ChunkPos(64,0);var moved=new ChunkPos(2,0);
        var index=index(q);
        q.register(home,List.of(row(moved,1)));q.register(far);q.unpack(home,0);
        Object originalGrid=field(index,"grid");
        check(originalGrid!=null,"origin dense index");
        q.unload(home,0);q.shrinkIdle();
        check(q.loaded(far)&&field(index,"grid")==originalGrid,"empty container still owns its slot");
        q.unload(far,0);
        eq(q.due(5),List.of());
        var keys=q.nextTicks();eq(keys,List.of(Map.entry(moved.pack(),5L)));
        q.shrinkIdle();q.shrinkIdle();
        check(field(index,"grid")==null,"idle dense index released");
        eq(q.nextTicks(),keys);
        // Java's collapsed alarm/collect phase applies the deferred table removal
        // on collect, unlike Calx's due_fast/sweep_at split.
        eq(q.collect(5,4,Set.of(),false),List.of());eq(q.nextTicks(),List.of());
        q.register(far);
        check(q.loaded(far)&&field(index,"grid")==null,"far-only owner must not allocate grid");
        q.register(home);
        check(field(index,"grid")!=null&&field(index,"grid")!=originalGrid,"fresh origin index allocated");
        check(q.loaded(home)&&q.loaded(far)&&!q.loaded(moved),"correct restored membership");
    }

    private static void indexChurn()throws Exception{
        var q=new ScheduledBlockTicks();var index=index(q);
        var mirror=new HashMap<ChunkPos,List<Saved>>();var keys=new ArrayList<ChunkPos>();
        for(int x:new int[]{-92,-65,-64,-63,-1,0,1,62,63,64,65,92})
            for(int z:new int[]{-65,-64,0,63,64})keys.add(new ChunkPos(x,z));
        var random=new SplittableRandom(1739);
        long checks=0;
        for(int step=0;step<12000;step++){
            var k=keys.get(random.nextInt(keys.size()));
            if(random.nextBoolean()){
                List<Saved> r=step%7==0?List.of():List.of(row(k,step+1));
                q.register(k,r);mirror.put(k,r);
            }else eq(q.unload(k,0),Optional.ofNullable(mirror.remove(k)));
            if(step%229==0)q.shrinkIdle();
            eq(q.count(),mirror.values().stream().mapToLong(List::size).sum());
            // Verify every vector slot and swapped-tail repair across near and far bounds.
            var slotKeys=(ArrayList<?>)field(index,"keys");
            var slotMap=(HashMap<?,?>)field(index,"slots");
            var values=(ArrayList<?>)field(index,"values");
            var grid=(int[])field(index,"grid");
            eq(slotKeys.size(),mirror.size());eq(slotMap.size(),mirror.size());eq(values.size(),mirror.size());
            for(var pos:keys){
                long packed=pos.pack();
                var expected=mirror.get(pos);
                eq(q.loaded(pos),expected!=null);eq(q.save(pos,0),Optional.ofNullable(expected));
                Integer slot=(Integer)slotMap.get(packed);
                if(slot!=null)eq(slotKeys.get(slot),packed);
                if(grid!=null&&pos.x()>=-64&&pos.x()<64&&pos.z()>=-64&&pos.z()<64)
                    eq(grid[(pos.z()+64)*128+pos.x()+64],slot==null?-1:slot.intValue());
                checks++;
            }
        }
        for(var k:keys)q.unload(k,0);
        q.shrinkIdle();check(field(index,"grid")==null,"churn final release");eq(q.count(),0L);
        System.out.println(checks+" membership/saved body checks over 12000 register/replace/remove transitions");
    }
    public static void main(String[] args)throws Exception{
        idleRelocated();indexChurn();
        System.out.println("native idle container-index lifecycle and preserved relocated due row passed");
    }
}
