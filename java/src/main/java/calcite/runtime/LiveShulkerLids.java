package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.world.VanillaWorldRegistries;
import java.util.*;
import java.util.function.Predicate;

/** Dimension-local container openers and block events. A reopened menu must not close a new block entity. */
final class LiveShulkerLids {
    private static final byte CLOSED=0,OPENING=1,OPEN=2,CLOSING=3;
    static final class Lid {
        int viewers,menus; byte phase; float previous,progress;
        void event(int count){
            viewers=count;
            if(count==0)phase=CLOSING;else if(count==1)phase=OPENING;
        }
        void tick(){
            previous=progress;
            if(phase==OPENING){progress+=.1F;if(progress>=1){progress=1;phase=OPEN;}}
            else if(phase==CLOSING){progress-=.1F;if(progress<=0){progress=0;phase=CLOSED;}}
        }
        float observed(){return previous+(progress-previous);}
    }
    private record Event(BlockPos pos,Lid lid,int block,int count) {}
    private final Map<BlockPos,Lid> live=new LinkedHashMap<>();
    private final LinkedHashSet<Event> events=new LinkedHashSet<>();
    private LiveBlockPublications output;
    private String dimension;
    private java.util.random.RandomGenerator random;
    private java.util.function.LongSupplier soundSeed;
    private java.util.function.ObjIntConsumer<BlockPos> neighbors=(p,s)->{};
    void feedback(LiveBlockPublications out,String dim,java.util.random.RandomGenerator random,java.util.function.LongSupplier soundSeed){
        this.output=Objects.requireNonNull(out);this.dimension=Objects.requireNonNull(dim);
        this.random=Objects.requireNonNull(random);this.soundSeed=Objects.requireNonNull(soundSeed);
    }
    void neighbors(java.util.function.ObjIntConsumer<BlockPos> update){neighbors=Objects.requireNonNull(update);}
    private final TicketedStockLevel level;
    private boolean registered;
    LiveShulkerLids(TicketedStockLevel level){this.level=level;}
    private Predicate<Aabb> clearance=box->false;
    void clearance(Predicate<Aabb> probe){clearance=Objects.requireNonNull(probe);}
    int phase(BlockPos pos){var lid=live.get(pos);return lid==null?CLOSED:lid.phase;}
    boolean active(BlockPos pos){return phase(pos)!=CLOSED;}
    float progress(BlockPos pos){var lid=live.get(pos);return lid==null?0:lid.observed();}
    boolean canOpen(BlockPos p,int state){
        if(!ResidentSpawnPosition.lidded(state))return false;
        if(active(p))return true;
        int[] v=direction(state);
        var room=new Aabb(p.x()+(v[0]<0?-.5:v[0]>0?1:0),p.y()+(v[1]<0?-.5:v[1]>0?1:0),p.z()+(v[2]<0?-.5:v[2]>0?1:0),
                p.x()+(v[0]<0?0:v[0]>0?1.5:1),p.y()+(v[1]<0?0:v[1]>0?1.5:1),p.z()+(v[2]<0?0:v[2]>0?1.5:1));
        return clearance.test(room.deflate(1e-6));
    }
    final class Menu {
        private final BlockPos pos;
        private final int block;
        private Lid owner;
        private Menu(BlockPos pos,int block,Lid owner){this.pos=pos;this.block=block;this.owner=owner;}
        boolean live(){return owner!=null&&live.get(pos)==owner;}
        void close(boolean spectator){
            var lid=owner;
            owner=null;
            if(lid==null||live.get(pos)!=lid)return;
            lid.menus--;
            if(!spectator)count(pos,lid,block,false);
            else if(lid.menus==0&&lid.viewers==0&&lid.phase==CLOSED&&events.stream().noneMatch(e->e.lid==lid))
                live.remove(pos,lid);
        }
    }
    Menu opened(BlockPos p,boolean spectator){
        if(!registered){level.onFullExit(this::unload);registered=true;}
        var lid=live.computeIfAbsent(p,k->new Lid());
        int block=VanillaWorldRegistries.v26_4_1().blockType(level.block(p).orElseThrow());
        lid.menus++;
        if(!spectator)count(p,lid,block,true);
        return new Menu(p,block,lid);
    }
    private void count(BlockPos p,Lid lid,int block,boolean opening){
        if(opening&&lid.viewers<0)lid.viewers=0;
        int n=opening?++lid.viewers:--lid.viewers;
        events.add(new Event(p,lid,block,n));
        if(output!=null&&(opening?n==1:n<=0))
            output.shulkerSound(dimension,p,opening,random.nextFloat()*.1F+.9F,soundSeed.getAsLong());
    }
    void runEvents(Set<BlockPos.ChunkPos> ticking){
        for(var it=events.iterator();it.hasNext();){
            var e=it.next();
            if(!ticking.contains(e.pos.chunk()))continue;
            it.remove();
            if(live.get(e.pos)!=e.lid)continue;
            int s=level.block(e.pos).orElse(-1);
            if(s<0||VanillaWorldRegistries.v26_4_1().blockType(s)!=e.block)continue;
            e.lid.event(e.count);
            if(output!=null)output.shulkerEvent(dimension,e.pos,e.block,e.count);
        }
    }
    void animate(Set<BlockPos.ChunkPos> ticking){
        // A neighbor notification can replace or unload a different lid.
        for(var p:List.copyOf(live.keySet())){
            var lid=live.get(p);if(lid==null||!ticking.contains(p.chunk()))continue;
            byte phase=lid.phase;lid.tick();
            if((phase==OPENING&&(lid.previous==0||lid.progress==1))
                    ||(phase==CLOSING&&(lid.previous==1||lid.progress==0))){
                int state=level.block(p).orElse(-1);
                if(state>=0)neighbors.accept(p,state);
            }
            if(lid.phase==CLOSED&&lid.viewers<=0&&lid.menus==0)live.remove(p,lid);
        }
    }
    void tick(Set<BlockPos.ChunkPos> ticking){runEvents(ticking);animate(ticking);}
    boolean present(){return !live.isEmpty();}
    void changed(long pos,int before,int after){
        if(!ResidentSpawnPosition.lidded(before))return;
        var registry=VanillaWorldRegistries.v26_4_1();
        if(!ResidentSpawnPosition.lidded(after)||registry.blockType(before)!=registry.blockType(after)){
            var p=BlockPos.unpack(pos);live.remove(p);events.removeIf(e->e.pos.equals(p));
        }
    }
    void unload(calcite.world.ChunkPos chunk){
        Predicate<BlockPos> retired=p->(p.x()>>4)==chunk.x()&&(p.z()>>4)==chunk.z();
        live.keySet().removeIf(retired);events.removeIf(e->retired.test(e.pos));
    }
    private static final int[][] STEPS={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static int[] direction(int state){
        String name=VanillaWorldRegistries.v26_4_1().commandText(state);
        return STEPS[switch(name.substring(name.indexOf('=')+1,name.length()-1)){
            case "down"->0;case "north"->2;case "south"->3;case "west"->4;case "east"->5;default->1;
        }];
    }
    static Aabb box(int state,float progress){
        var v=direction(state);double d=.5F*progress;
        return new Aabb(Math.min(0,d*v[0]),Math.min(0,d*v[1]),Math.min(0,d*v[2]),
                1+Math.max(0,d*v[0]),1+Math.max(0,d*v[1]),1+Math.max(0,d*v[2]));
    }
}
