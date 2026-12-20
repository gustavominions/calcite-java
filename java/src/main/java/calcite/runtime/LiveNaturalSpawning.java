package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.concurrent.ThreadLocalRandom;

/** Natural spawning for the resident species supported by the live entity owner. */
final class LiveNaturalSpawning {
    private final LiveItemEntities.World world;
    private final LiveResidentMobs mobs;
    private final StockSpawnSettings settings;
    private Predicate<LiveItemEntities.NaturalSpawn> gate=ignored->true;
    LiveNaturalSpawning(LiveItemEntities.World world,LiveResidentMobs mobs,StockSpawnSettings settings){
        this.world=world;this.mobs=mobs;this.settings=settings;
    }
    void gate(Predicate<LiveItemEntities.NaturalSpawn> gate){this.gate=Objects.requireNonNull(gate);}
    void tick(Set<ChunkPos> ticking,long time,int difficulty,LiveExperienceOrbs.Activate activate,
              ToLongFunction<String> untouched)throws IOException{
        var players=mobs.playerPositions();
        if(players.isEmpty()||ticking.isEmpty())return;
        var chunks=new ArrayList<ChunkPos>();
        for(var chunk:ticking){
            double x=chunk.x()*16+8,z=chunk.z()*16+8;
            if(players.stream().anyMatch(p->Math.abs(p.x()-x)<=128&&Math.abs(p.z()-z)<=128))chunks.add(chunk);
        }
        if(chunks.isEmpty())return;
        var random=ThreadLocalRandom.current();
        Collections.shuffle(chunks,random);
        // Limit work per owner turn while rotating through all eligible columns.
        for(int n=0;n<Math.min(8,chunks.size());n++){
            var chunk=chunks.get(n);
            if(difficulty>0)attempt(chunk,"monster",70,chunks.size(),players,random,activate,untouched);
            if(time%400==0)attempt(chunk,"creature",10,chunks.size(),players,random,activate,untouched);
        }
    }
    private void attempt(ChunkPos chunk,String category,int cap,int eligible,List<Vec3> players,
                         java.util.random.RandomGenerator random,LiveExperienceOrbs.Activate activate,
                         ToLongFunction<String> untouched)throws IOException{
        long count=mobs.count(category,settings)+untouched.applyAsLong(category);
        int limit=cap*eligible/289;
        if(count>=Math.max(1,limit))return;
        int x=chunk.x()*16+random.nextInt(16),z=chunk.z()*16+random.nextInt(16);
        var surface=world.surface(x,z);if(surface.isEmpty())return;
        int y=surface.getAsInt();
        if(category.equals("monster"))y-=random.nextInt(16);
        var origin=new BlockPos(x,y,z);
        String biome=world.biome(origin).orElse(null);if(biome==null)return;
        var entries=settings.entries(biome,category);
        int weight=0;for(var e:entries)weight=Math.addExact(weight,e.weight());
        if(weight<=0)return;
        int roll=random.nextInt(weight);StockSpawnSettings.Entry selected=null;
        for(var e:entries){roll-=e.weight();if(roll<0){selected=e;break;}}
        if(selected==null)return;
        var type=LiveResidentMobs.type(selected.type());if(type==null)return;
        int size=random.nextInt(selected.min(),selected.max()+1),made=0;
        for(int i=0;i<size*3&&made<size&&count<Math.max(1,limit);i++){
            int px=x+random.nextInt(6)-random.nextInt(6),pz=z+random.nextInt(6)-random.nextInt(6);
            var pos=new BlockPos(px,y,pz);
            var at=new Vec3(px+.5,y,pz+.5);
            if(!world.biome(pos).filter(biome::equals).isPresent()||!world.canStand(pos,type.width(),type.height()))continue;
            double nearest=Double.POSITIVE_INFINITY;
            for(var player:players){
                double dx=player.x()-at.x(),dy=player.y()-at.y(),dz=player.z()-at.z();
                nearest=Math.min(nearest,dx*dx+dy*dy+dz*dz);
            }
            if(!NaturalMobDistance.canSpawn(nearest))continue;
            if(category.equals("creature")&&(!world.grassBelow(pos)||world.light(pos,true)<=8))continue;
            if(category.equals("monster")&&(world.light(pos,false)>0||world.light(pos,true)>0))continue;
            var column=ChunkPos.containing(at.x(),at.z());
            if(!world.available(column))continue;
            boolean baby=category.equals("creature")&&made>0&&random.nextInt(20)==0;
            var reserved=mobs.reserve(selected.type(),at,random.nextFloat()*360,0,baby);
            if(reserved==null||!gate.test(new LiveItemEntities.NaturalSpawn(
                    reserved.entity(),reserved.uuid(),reserved.type(),reserved.position(),reserved.yaw(),
                    LiveResidentMobs.type(reserved.type()).health(),reserved.baby())))continue;
            activate.at(column);
            if(mobs.spawn(reserved)){made++;count++;}
        }
    }
}
