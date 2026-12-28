package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.LiveChunkEditor;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.function.*;
import java.util.random.RandomGenerator;

/** Calx ContainerOpenersCounter for ordinary/trapped chests and barrels, on the dimension owner. */
final class LiveContainerOpeners {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final class Counter {
        final Set<Menu> menus=new LinkedHashSet<>();
        int count,pending;
        double range;
    }
    private record Event(BlockPos pos,Counter identity,int block,int count){}
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final Map<BlockPos,Counter> counters=new LinkedHashMap<>();
    private final Set<Event> events=new LinkedHashSet<>();
    private LiveBlockPublications output;
    private LiveBlockUpdates blocks;
    private String dimension;
    private RandomGenerator random;
    private LongSupplier seeds;
    private boolean registered;

    LiveContainerOpeners(TicketedStockLevel level,LivePlayWorld world){this.level=level;this.world=world;}
    void feedback(LiveBlockPublications out,String dim,RandomGenerator rng,LongSupplier seeds,LiveBlockUpdates blocks){
        output=Objects.requireNonNull(out);dimension=Objects.requireNonNull(dim);
        random=Objects.requireNonNull(rng);this.seeds=Objects.requireNonNull(seeds);this.blocks=Objects.requireNonNull(blocks);
    }
    final class Menu {
        private final Map<BlockPos,Counter> parts;
        private final BooleanSupplier spectator;
        private final Supplier<Aabb> viewer;
        private Menu(Map<BlockPos,Counter> parts,BooleanSupplier spectator,Supplier<Aabb> viewer){
            this.parts=parts;this.spectator=spectator;this.viewer=viewer;
        }
        boolean live(){
            for(var entry:parts.entrySet())if(counters.get(entry.getKey())!=entry.getValue())return false;
            return true;
        }
        boolean within(BlockPos p,double range){
            if(spectator.getAsBoolean())return false;
            Aabb box=viewer.get();
            return box==null||box.intersects(new Aabb(p.x()-range,p.y()-range,p.z()-range,
                    p.x()+1+range,p.y()+1+range,p.z()+1+range));
        }
        void close(boolean spectatorNow){
            for(var entry:parts.entrySet()){
                var p=entry.getKey();var counter=entry.getValue();
                if(counters.get(p)!=counter||!counter.menus.remove(this))continue;
                if(!spectatorNow&&counter.count>0){
                    int old=counter.count--;
                    if(counter.count==0){counter.range=0;opened(p,false);}
                    changedCount(p,counter,old);
                }
                retire(p,counter);
            }
        }
    }
    Menu open(List<BlockPos> parts,BooleanSupplier spectator,Supplier<Aabb> viewer){
        if(!registered){level.onFullExit(this::unload);registered=true;}
        var ids=new LinkedHashMap<BlockPos,Counter>();
        for(var p:parts)ids.put(p,counters.computeIfAbsent(p,at->new Counter()));
        var menu=new Menu(ids,spectator,viewer);
        for(var entry:ids.entrySet()){
            var p=entry.getKey();var counter=entry.getValue();
            counter.menus.add(menu);
            if(spectator.getAsBoolean())continue;
            int old=counter.count++;
            counter.range=Math.max(counter.range,4.5);
            if(old==0){opened(p,true);schedule(p);}
            changedCount(p,counter,old);
        }
        return menu;
    }
    int count(BlockPos p){var counter=counters.get(p);return counter==null?0:counter.count;}
    private void schedule(BlockPos p){
        if(blocks!=null)world.scheduleBlock(blocks.blockKind(world.state(p).orElseThrow()),p,5,0);
    }
    void recheck(BlockPos p){
        var c=counters.get(p);
        if(c==null)return;
        int old=c.count,found=0;double range=c.range+4;
        for(var viewer:c.menus)if(viewer.within(p,range))found++;
        c.count=found;c.range=found==0?0:4.5;
        if(old!=found){
            if(old==0)opened(p,true);
            else if(found==0)opened(p,false);
        }
        changedCount(p,c,old);
        if(found>0)schedule(p);
        retire(p,c);
    }
    private void opened(BlockPos p,boolean open){
        int s=world.state(p).orElse(-1);
        if(s<0)return;
        String name=LiveChunkEditor.countedId(s);
        if(name==null)return;
        double x=p.x()+.5,y=p.y()+.5,z=p.z()+.5;
        String sound="minecraft:block.chest.";
        if(name.equals("minecraft:barrel")){
            sound="minecraft:block.barrel.";
            if(blocks!=null){
                switch(blocks.prop(s,"facing")){
                    case "up"->y+=.5;case "down"->y-=.5;case "north"->z-=.5;case "south"->z+=.5;
                    case "west"->x-=.5;case "east"->x+=.5;
                    default->{}
                }
            }
        }else if(blocks!=null){
            String type=blocks.prop(s,"type");
            if("left".equals(type))return;
            if("right".equals(type))switch(blocks.prop(s,"facing")){
                case "north"->x-=.5;case "south"->x+=.5;case "east"->z-=.5;case "west"->z+=.5;default->{}
            }
        }
        if(output!=null)output.containerSound(dimension,new Vec3(x,y,z),sound+(open?"open":"close"),
                random.nextFloat()*.1F+.9F,seeds.getAsLong());
        if(name.equals("minecraft:barrel")&&blocks!=null)
            try{world.replace(p,blocks.with(s,"open",Boolean.toString(open)));}
            catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private void changedCount(BlockPos p,Counter c,int old){
        int s=world.state(p).orElse(-1);
        if(s<0)return;
        String name=LiveChunkEditor.countedId(s);
        if(name==null||name.equals("minecraft:barrel"))return;
        if(events.add(new Event(p,c,R.blockType(s),c.count)))c.pending++;
        if(old!=c.count&&name.equals("minecraft:trapped_chest")&&blocks!=null)blocks.trappedChanged(p,s);
    }
    void runEvents(Set<BlockPos.ChunkPos> ticking){
        for(var it=events.iterator();it.hasNext();){
            var e=it.next();
            if(!ticking.contains(e.pos.chunk()))continue;
            it.remove();
            e.identity.pending--;
            if(counters.get(e.pos)!=e.identity)continue;
            int s=world.state(e.pos).orElse(-1);
            if(s>=0&&R.blockType(s)==e.block&&output!=null)output.shulkerEvent(dimension,e.pos,e.block,e.count);
            retire(e.pos,e.identity);
        }
    }
    void changed(long packed,int old,int state){
        if(Objects.equals(LiveChunkEditor.countedId(old),LiveChunkEditor.countedId(state)))return;
        var at=BlockPos.unpack(packed);
        counters.remove(at);events.removeIf(e->e.pos.equals(at));
    }
    void unload(ChunkPos column){
        counters.keySet().removeIf(p->p.x()>>4==column.x()&&p.z()>>4==column.z());
        events.removeIf(e->e.pos.x()>>4==column.x()&&e.pos.z()>>4==column.z());
    }
    private void retire(BlockPos p,Counter c){
        if(c!=null&&c.count==0&&c.menus.isEmpty()&&c.pending==0)counters.remove(p,c);
    }
    boolean cloneIdle(BlockPos pos){return !counters.containsKey(pos)&&events.stream().noneMatch(event->event.pos.equals(pos));}
    boolean present(){return !counters.isEmpty()||!events.isEmpty();}
}
