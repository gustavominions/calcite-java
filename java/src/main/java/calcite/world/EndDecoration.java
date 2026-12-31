package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** End biome vegetation, gateways, podiums, and crystals in a detached generation region. */
final class EndDecoration {
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int AIR=FeatureRegion.AIR,END_STONE=state("end_stone"),BEDROCK=state("bedrock"),
            GATEWAY=state("end_gateway"),PORTAL=state("end_portal"),OBSIDIAN=state("obsidian"),
            TORCH=state("wall_torch"),BARS=state("iron_bars"),FIRE=state("fire"),PLANT=state("chorus_plant"),
            FLOWER=state("chorus_flower"),RIPE=FeatureFacts.property(FLOWER,"age","5");
    private static final String[] SIDES={"north","east","south","west"};
    private static final int[] DX={0,1,0,-1},DZ={-1,0,1,0};

    private EndDecoration() {}
    private static int state(String name) { return SurfaceAssets.state("minecraft:"+name); }
    private static boolean same(int a,int b) { return FeatureFacts.blockId(a)==FeatureFacts.blockId(b); }
    private static Pos side(Pos p,int i) { return p.move(DX[i],0,DZ[i]); }
    private static int bool(int state,String name,boolean value) {
        int result=FeatureFacts.property(state,name,value?"true":"false");
        if(result<0) throw new IllegalStateException("invalid End feature state property "+name);
        return result;
    }

    static boolean chorus(FeatureRegion world,WorldgenRandom random,Pos root) {
        var support=world.facts().resolve("block","#minecraft:supports_chorus_plant");
        if(!PROPERTIES.air(world.state(root))||!support.contains(FeatureFacts.block(world.state(root.move(0,-1,0)))))
            return false;
        world.set(root,chorusConnections(world,root,support),2);
        grow(world,random,root,root,0,support);
        return true;
    }

    private static int chorusConnections(FeatureRegion world,Pos p,List<String> support) {
        int out=PLANT,below=world.state(p.move(0,-1,0));
        out=bool(out,"down",chorusState(below)||support.contains(FeatureFacts.block(below)));
        out=bool(out,"up",chorusState(world.state(p.move(0,1,0))));
        for(int i=0;i<4;i++) out=bool(out,SIDES[i],chorusState(world.state(side(p,i))));
        return out;
    }

    private static boolean chorusState(int state) { return same(state,PLANT)||same(state,FLOWER); }

    private static boolean airAround(FeatureRegion world,Pos p,int except) {
        for(int i=0;i<4;i++) if(i!=except&&!PROPERTIES.air(world.state(side(p,i)))) return false;
        return true;
    }

    private static void grow(FeatureRegion world,WorldgenRandom random,Pos p,Pos root,int depth,List<String> support) {
        int height=random.nextInt(4)+(depth==0?2:1);
        for(int i=1;i<=height;i++) {
            var next=p.move(0,i,0);
            if(!airAround(world,next,-1)) return;
            world.set(next,chorusConnections(world,next,support),2);
            var below=next.move(0,-1,0);
            world.set(below,chorusConnections(world,below,support),2);
        }
        boolean placed=false;
        if(depth<4) {
            int count=random.nextInt(4)+(depth==0?1:0);
            for(int i=0;i<count;i++) {
                int direction=random.nextInt(4);
                var top=p.move(0,height,0);
                var branch=side(top,direction);
                if(Math.abs(branch.x()-root.x())<8&&Math.abs(branch.z()-root.z())<8
                        &&PROPERTIES.air(world.state(branch))&&PROPERTIES.air(world.state(branch.move(0,-1,0)))
                        &&airAround(world,branch,(direction+2)&3)) {
                    placed=true;
                    world.set(branch,chorusConnections(world,branch,support),2);
                    world.set(top,chorusConnections(world,top,support),2);
                    grow(world,random,branch,root,depth+1,support);
                }
            }
        }
        if(!placed) world.set(p.move(0,height,0),RIPE,2);
    }

    record Gateway(int[] exit,boolean exact) {
        static Gateway read(Map<?,?> raw) {
            return new Gateway(raw.containsKey("exit")?point(raw.get("exit")):null,SurfaceAssets.bool(raw.get("exact")));
        }
        boolean place(FeatureRegion world,Pos center) {
            for(int dz=-1;dz<=1;dz++) for(int dy=-2;dy<=2;dy++) for(int dx=-1;dx<=1;dx++) {
                var p=center.move(dx,dy,dz);
                if(dx==0&&dy==0&&dz==0) {
                    world.set(p,GATEWAY,3);
                    if(exit!=null) world.gatewayExit(p,exit,exact);
                } else if(dy!=0&&(Math.abs(dy)==2?dx==0&&dz==0:dx==0||dz==0)) world.set(p,BEDROCK,3);
                else world.set(p,AIR,3);
            }
            return true;
        }
    }

    static boolean podium(FeatureRegion world,Pos center,boolean active) {
        for(int z=-4;z<=4;z++) for(int y=-1;y<=32;y++) for(int x=-4;x<=4;x++) {
            int distance=x*x+y*y+z*z;
            boolean inner=distance<=6;
            if(distance>=13) continue;
            var p=center.move(x,y,z);
            if(y<0&&inner||y==0&&!inner) world.set(p,BEDROCK,3);
            else {
                int replacement=y<0?END_STONE:y==0&&active?PORTAL:AIR;
                if(!active) world.set(p,replacement,3);
                else {
                    int current=world.state(p);
                    if(!same(current,replacement)) {
                        if(!PROPERTIES.air(current)) world.set(p,AIR,3);
                        world.set(p,replacement,3);
                    }
                }
            }
        }
        for(int dy=0;dy<4;dy++) world.set(center.move(0,dy,0),BEDROCK,3);
        for(int side=0;side<4;side++)
            world.set(side(center.move(0,2,0),side),FeatureFacts.property(TORCH,"facing",SIDES[side]),3);
        return true;
    }

    static final class Spikes {
        private record Seeded(long seed,EndSpikeLayout layout){}
        private final EndSpikeLayout explicit;
        private final boolean invulnerable;
        private final int[] beam;
        // A detached builder may be reused with another region/seed. Publish
        // one immutable layout and its exact seed together; never cache a
        // world, entity, placement RNG, or results of generation.
        private volatile Seeded seeded;
        private Spikes(List<EndSpikeLayout.Spike> explicit,boolean invulnerable,int[] beam){
            this.explicit=EndSpikeLayout.explicit(explicit);this.invulnerable=invulnerable;
            this.beam=beam==null?null:beam.clone();
        }
        private EndSpikeLayout layout(long seed){
            if(!explicit.ordered().isEmpty())return explicit;
            var ready=seeded;
            if(ready==null||ready.seed()!=seed){
                ready=new Seeded(seed,EndSpikeLayout.of(seed));
                seeded=ready;
            }
            return ready.layout();
        }
        static Spikes read(Map<?,?> raw) {
            var list=new ArrayList<EndSpikeLayout.Spike>();
            for(var value:ClimateRouter.list(raw.get("spikes"))) {
                var spike=SurfaceAssets.map(value);
                int radius=integer(spike,"radius"),height=integer(spike,"height");
                if(radius< -16||radius>16||height< -4096||height>4096||list.size()>=64)
                    throw new UnsupportedOperationException("explicit End spike exceeds detached region limits");
                list.add(new EndSpikeLayout.Spike(integer(spike,"centerX"),integer(spike,"centerZ"),radius,height,
                         spike.containsKey("guarded")&&SurfaceAssets.bool(spike.get("guarded"))));
            }
            return new Spikes(List.copyOf(list),raw.containsKey("crystal_invulnerable")&&SurfaceAssets.bool(raw.get("crystal_invulnerable")),
                              raw.containsKey("crystal_beam_target")?point(raw.get("crystal_beam_target")):null);
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos at) {
            for(var spike:layout(world.seed()).atChunk(at.x()>>4,at.z()>>4)) {
                blocks(world,spike);
                var pos=new Pos(spike.x(),spike.height()+1,spike.z());
                world.addEntity(pos,crystal(pos,random.nextFloat()*360.0f,invulnerable,beam));
                world.set(pos.move(0,-1,0),BEDROCK,3);
                world.set(pos,FIRE,3); // Bedrock placed just below has a full sturdy upward face.
            }
            return true;
        }
    }

    private static int integer(Map<?,?> raw,String key) { return raw.containsKey(key)?SurfaceAssets.i(raw.get(key)):0; }
    private static int[] point(Object raw) {
        var coords=ClimateRouter.list(raw);
        if(coords.size()!=3) throw new IllegalArgumentException("expected End feature position");
        return new int[]{SurfaceAssets.i(coords.get(0)),SurfaceAssets.i(coords.get(1)),SurfaceAssets.i(coords.get(2))};
    }

    private static void blocks(FeatureRegion world,EndSpikeLayout.Spike s) {
        var base=new Pos(s.x(),0,s.z());
        int limit=s.radius()*s.radius()+1;
        // Writes outside the dimension height have no side effects.
        int last=Math.min(s.height()+11,world.level().topExclusive());
        for(int z=-s.radius();z<=s.radius();z++) for(int y=world.level().minY();y<last;y++)
            for(int x=-s.radius();x<=s.radius();x++) {
                if(x*x+z*z<=limit&&y<s.height()) world.set(base.move(x,y,z),OBSIDIAN,3);
                else if(y>65) world.set(base.move(x,y,z),AIR,3);
            }
        if(s.guarded()) for(int x=-2;x<=2;x++) for(int z=-2;z<=2;z++) for(int y=0;y<=3;y++) {
            boolean sideX=Math.abs(x)==2,sideZ=Math.abs(z)==2,top=y==3;
            if(sideX||sideZ||top) {
                int bars=bool(BARS,"north",(sideX||top)&&z!=-2);
                bars=bool(bars,"south",(sideX||top)&&z!=2);
                bars=bool(bars,"west",(sideZ||top)&&x!=-2);
                bars=bool(bars,"east",(sideZ||top)&&x!=2);
                world.set(base.move(x,s.height()+y,z),bars,3);
            }
        }
    }

    private static CompoundTag crystal(Pos pos,float yaw,boolean invulnerable,int[] beam) {
        var nbt=new HashMap<String,Tag>();
        nbt.put("id",new StringTag("minecraft:end_crystal"));
        nbt.put("Pos",new ListTag(6,List.of(new DoubleTag(pos.x()+.5),new DoubleTag(pos.y()),new DoubleTag(pos.z()+.5))));
        nbt.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        nbt.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(0))));
        nbt.put("fall_distance",new DoubleTag(0)); nbt.put("Fire",new ShortTag((short)0)); nbt.put("Air",new ShortTag((short)300));
        nbt.put("OnGround",new ByteTag((byte)0)); nbt.put("Invulnerable",new ByteTag((byte)(invulnerable?1:0)));
        nbt.put("PortalCooldown",new IntTag(0));
        var uuid=UUID.randomUUID(); long hi=uuid.getMostSignificantBits(),lo=uuid.getLeastSignificantBits();
        nbt.put("UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}));
        if(beam!=null) nbt.put("beam_target",new IntArrayTag(beam));
        nbt.put("ShowBottom",new ByteTag((byte)1));
        return new CompoundTag(nbt);
    }
}
