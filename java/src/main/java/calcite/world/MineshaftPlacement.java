package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Place mineshaft rooms, crossings, stairs and corridors in the decorated chunk. */
final class MineshaftPlacement {
    private final FeatureRegion region;
    private final FeatureFacts facts;
    private final int cx,cz;
    private final Set<String> blocking;
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static final int AIR=state("cave_air"),WEB=state("cobweb"),RAIL=state("rail"),CHAIN=state("iron_chain");
    private StructureStarts.Box bounds;
    private int direction,log,planks,fence;
    MineshaftPlacement(FeatureRegion region,FeatureFacts facts,int cx,int cz) {
        this.region=region;this.facts=facts;this.cx=cx;this.cz=cz;
        blocking=Set.copyOf(facts.resolve("worldgen/biome","#minecraft:mineshaft_blocking"));
    }
    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        bounds=piece.box();direction=piece.direction();
        boolean mesa=integer(piece,"MST")==1;
        String wood=mesa?"dark_oak":"oak";
        log=state(wood+"_log");planks=state(wood+"_planks");fence=state(wood+"_fence");
        if(invalid())return piece;
        switch(piece.id()) {
            case "minecraft:msroom" -> room(piece);
            case "minecraft:msstairs" -> {
                box(0,5,0,2,7,1,AIR,AIR,false);
                box(0,0,7,2,2,8,AIR,AIR,false);
                for(int i=0;i<5;i++)box(0,5-i-(i<4?1:0),2+i,2,7-i,2+i,AIR,AIR,false);
            }
            case "minecraft:mscrossing" -> crossing(flag(piece,"tf"));
            case "minecraft:mscorridor" -> {
                boolean placed=corridor(random,flag(piece,"hr"),flag(piece,"sc"),flag(piece,"hps"),integer(piece,"Num"));
                var fields=new LinkedHashMap<String,Tag>(piece.extra());
                fields.put("hps",new ByteTag((byte)(placed?1:0)));
                return new StructureStarts.Piece(piece.id(),bounds,direction,piece.depth(),fields);
            }
            default -> throw new IllegalArgumentException("unknown mineshaft piece");
        }
        return piece;
    }
    private static int integer(StructureStarts.Piece p,String key) {
        return p.extra().get(key) instanceof IntTag n?n.value():0;
    }
    private static boolean flag(StructureStarts.Piece p,String key) {
        return p.extra().get(key) instanceof ByteTag n&&n.value()!=0;
    }
    private FeatureRegion.Pos pos(int x,int y,int z) {
        return switch(direction) {
            case 0 -> new FeatureRegion.Pos(bounds.minX()+x,bounds.minY()+y,bounds.minZ()+z);
            case 1 -> new FeatureRegion.Pos(bounds.maxX()-z,bounds.minY()+y,bounds.minZ()+x);
            case 2 -> new FeatureRegion.Pos(bounds.minX()+x,bounds.minY()+y,bounds.maxZ()-z);
            case 3 -> new FeatureRegion.Pos(bounds.minX()+z,bounds.minY()+y,bounds.minZ()+x);
            default -> new FeatureRegion.Pos(x,y,z);
        };
    }
    private boolean inside(FeatureRegion.Pos p) {
        return p.x()>>4==cx&&p.z()>>4==cz&&p.y()>=region.level().minY()+1&&p.y()<region.level().topExclusive();
    }
    private int get(FeatureRegion.Pos p){return inside(p)?region.state(p):AIR;}
    private int get(int x,int y,int z){return get(pos(x,y,z));}
    private boolean air(int s){return ChunkProperties.vanilla26_4_1().air(s);}
    private boolean replaceable(int s) {
        String n=FeatureFacts.block(s);
        return air(s)||facts.liquid(s)!=0||n.equals("minecraft:glow_lichen")||n.equals("minecraft:seagrass")||n.equals("minecraft:tall_seagrass");
    }
    private void put(int s,int x,int y,int z) {
        var p=pos(x,y,z);if(!inside(p))return;
        int old=region.state(p);
        String name=FeatureFacts.block(old);
        if(name.equals(FeatureFacts.block(log))||name.equals(FeatureFacts.block(planks))||
                name.equals(FeatureFacts.block(fence))||name.equals("minecraft:iron_chain"))return;
        int mirror=direction==0||direction==1?1:0,turn=direction==1||direction==3?1:0;
        region.set(p,StockBlockTransforms.rotate(StockBlockTransforms.mirror(s,mirror),turn),2);
    }
    private void box(int x0,int y0,int z0,int x1,int y1,int z1,int edge,int fill,boolean skipAir) {
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++) {
            if(skipAir&&air(get(x,y,z)))continue;
            put(y==y0||y==y1||x==x0||x==x1||z==z0||z==z1?edge:fill,x,y,z);
        }
    }
    private void maybeBox(WorldgenRandom random,float chance,int x0,int y0,int z0,int x1,int y1,int z1,
                          int edge,int fill,boolean skipAir,boolean interior) {
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++) {
            if(random.nextFloat()>chance||skipAir&&air(get(x,y,z))||interior&&!interior(x,y,z))continue;
            put(y==y0||y==y1||x==x0||x==x1||z==z0||z==z1?edge:fill,x,y,z);
        }
    }
    private boolean interior(int x,int y,int z) {
        var p=pos(x,y+1,z);
        return inside(p)&&p.y()<region.height(WorldChunk.Heightmap.OCEAN_FLOOR_WG,p.x(),p.z());
    }
    private boolean invalid() {
        int x0=Math.max(bounds.minX()-1,cx<<4),x1=Math.min(bounds.maxX()+1,(cx<<4)+15);
        int z0=Math.max(bounds.minZ()-1,cz<<4),z1=Math.min(bounds.maxZ()+1,(cz<<4)+15);
        int y0=Math.max(bounds.minY()-1,region.level().minY()+1),y1=Math.min(bounds.maxY()+1,region.level().topExclusive()-1);
        if(blocking.contains(region.biome(new FeatureRegion.Pos((x0+x1)/2,(y0+y1)/2,(z0+z1)/2))))return true;
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)
            if(facts.liquid(world(x,y0,z))!=0||facts.liquid(world(x,y1,z))!=0)return true;
        for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)
            if(facts.liquid(world(x,y,z0))!=0||facts.liquid(world(x,y,z1))!=0)return true;
        for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++)
            if(facts.liquid(world(x0,y,z))!=0||facts.liquid(world(x1,y,z))!=0)return true;
        return false;
    }
    private int world(int x,int y,int z){return region.state(new FeatureRegion.Pos(x,y,z));}
    private void plank(int x,int y,int z) {
        if(interior(x,y,z)&&!facts.sturdy(get(x,y,z),1))put(planks,x,y,z);
    }
    private boolean corridor(WorldgenRandom random,boolean rails,boolean spider,boolean placed,int sections) {
        int length=sections*5-1;
        box(0,0,0,2,1,length,AIR,AIR,false);
        maybeBox(random,.8f,0,2,0,2,2,length,AIR,AIR,false,false);
        if(spider)maybeBox(random,.6f,0,0,0,2,1,length,WEB,AIR,false,true);
        for(int section=0;section<sections;section++) {
            int z=2+section*5;
            support(random,z);
            int[] webs={0,z-1,2,z-1,0,z+1,2,z+1,0,z-2,2,z-2,0,z+2,2,z+2};
            for(int k=0;k<8;k++)cobweb(random,k<4?.1f:.05f,webs[k*2],2,webs[k*2+1]);
            if(random.nextInt(100)==0)minecart(random,2,0,z-1);
            if(random.nextInt(100)==0)minecart(random,0,0,z+1);
            if(spider&&!placed) {
                int sz=z-1+random.nextInt(3);var p=pos(1,0,sz);
                if(inside(p)&&interior(1,0,sz)) {
                    placed=true;region.set(p,state("spawner"),2);region.spawner(p,"minecraft:cave_spider");
                }
            }
        }
        for(int x=0;x<3;x++)for(int z=0;z<=length;z++)plank(x,-1,z);
        doubleSupport(2);if(sections>1)doubleSupport(length-2);
        if(rails) {
            int rail=FeatureFacts.property(RAIL,"shape","north_south");
            for(int z=0;z<=length;z++) {
                int floor=get(1,-1,z);
                if(!air(floor)&&facts.solidRender(floor)&&random.nextFloat()<(interior(1,0,z)?.7f:.9f))put(rail,1,0,z);
            }
        }
        return placed;
    }
    private void support(WorldgenRandom random,int z) {
        for(int x=0;x<=2;x++)if(air(get(x,3,z)))return;
        box(0,0,z,0,1,z,FeatureFacts.property(fence,"west","true"),AIR,false);
        box(2,0,z,2,1,z,FeatureFacts.property(fence,"east","true"),AIR,false);
        if(random.nextInt(4)==0) {
            box(0,2,z,0,2,z,planks,AIR,false);box(2,2,z,2,2,z,planks,AIR,false);
        } else {
            box(0,2,z,2,2,z,planks,AIR,false);
            if(random.nextFloat()<.05f)put(FeatureFacts.property(state("wall_torch"),"facing","south"),1,2,z-1);
            if(random.nextFloat()<.05f)put(FeatureFacts.property(state("wall_torch"),"facing","north"),1,2,z+1);
        }
    }
    private void cobweb(WorldgenRandom random,float chance,int x,int y,int z) {
        if(!interior(x,y,z)||random.nextFloat()>=chance)return;
        var p=pos(x,y,z);int[] dx={0,0,0,0,-1,1},dy={-1,1,0,0,0,0},dz={0,0,-1,1,0,0};
        int[] opposite={1,0,3,2,5,4};int count=0;
        for(int d=0;d<6;d++) {
            var q=p.move(dx[d],dy[d],dz[d]);
            if(inside(q)&&facts.sturdy(region.state(q),opposite[d])&&++count>=2){put(WEB,x,y,z);return;}
        }
    }
    private void minecart(WorldgenRandom random,int x,int y,int z) {
        var p=pos(x,y,z);
        if(!inside(p)||!air(region.state(p))||air(region.state(p.move(0,-1,0))))return;
        put(FeatureFacts.property(RAIL,"shape",random.nextBoolean()?"north_south":"east_west"),x,y,z);
        var uuid=UUID.nameUUIDFromBytes((region.seed()+":"+p).getBytes(StandardCharsets.UTF_8));
        long hi=uuid.getMostSignificantBits(),lo=uuid.getLeastSignificantBits();
        var tags=new LinkedHashMap<String,Tag>();
        tags.put("id",new StringTag("minecraft:chest_minecart"));
        tags.put("Pos",new ListTag(6,List.of(new DoubleTag(p.x()+.5),new DoubleTag(p.y()+.5),new DoubleTag(p.z()+.5))));
        tags.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        tags.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        tags.put("UUID",new IntArrayTag(new int[]{(int)(hi>>>32),(int)hi,(int)(lo>>>32),(int)lo}));
        tags.put("FlippedRotation",new ByteTag((byte)0));tags.put("HasTicked",new ByteTag((byte)1));
        tags.put("LootTable",new StringTag("minecraft:chests/abandoned_mineshaft"));
        tags.put("LootTableSeed",new LongTag(random.nextLong()));region.addEntity(p,new CompoundTag(tags));
    }
    private void doubleSupport(int z) {
        for(int side:new int[]{0,2})if(FeatureFacts.block(get(side,-1,z)).equals(FeatureFacts.block(planks)))pillar(side,-1,z);
    }
    private void pillar(int x,int y,int z) {
        var p=pos(x,y,z);if(!inside(p))return;
        boolean below=true,above=true;
        for(int d=1;below||above;d++) {
            if(below) {
                int at=p.y()-d,s=world(p.x(),at,p.z());boolean empty=replaceable(s)&&!FeatureFacts.block(s).equals("minecraft:lava");
                if(!empty&&facts.sturdy(s,1)) {
                    for(int by=at+1;by<p.y();by++)region.set(new FeatureRegion.Pos(p.x(),by,p.z()),log,2);
                    return;
                }
                below=d<=20&&empty&&at>region.level().minY()+1;
            }
            if(above) {
                int at=p.y()+d,s=world(p.x(),at,p.z());boolean empty=replaceable(s);
                if(!empty&&facts.sturdyCenter(s,0)) {
                    region.set(p.move(0,1,0),fence,2);
                    for(int by=p.y()+2;by<at;by++)region.set(new FeatureRegion.Pos(p.x(),by,p.z()),CHAIN,2);
                    return;
                }
                above=d<=50&&empty&&at<region.level().topExclusive()-1;
            }
        }
    }
    private void crossing(boolean two) {
        var b=bounds;
        if(two) {
            box(b.minX()+1,b.minY(),b.minZ(),b.maxX()-1,b.minY()+2,b.maxZ(),AIR,AIR,false);
            box(b.minX(),b.minY(),b.minZ()+1,b.maxX(),b.minY()+2,b.maxZ()-1,AIR,AIR,false);
            box(b.minX()+1,b.maxY()-2,b.minZ(),b.maxX()-1,b.maxY(),b.maxZ(),AIR,AIR,false);
            box(b.minX(),b.maxY()-2,b.minZ()+1,b.maxX(),b.maxY(),b.maxZ()-1,AIR,AIR,false);
            box(b.minX()+1,b.minY()+3,b.minZ()+1,b.maxX()-1,b.minY()+3,b.maxZ()-1,AIR,AIR,false);
        } else {
            box(b.minX()+1,b.minY(),b.minZ(),b.maxX()-1,b.maxY(),b.maxZ(),AIR,AIR,false);
            box(b.minX(),b.minY(),b.minZ()+1,b.maxX(),b.maxY(),b.maxZ()-1,AIR,AIR,false);
        }
        for(int x:new int[]{b.minX()+1,b.maxX()-1})for(int z:new int[]{b.minZ()+1,b.maxZ()-1})
            if(!air(get(x,b.maxY()+1,z)))box(x,b.minY(),z,x,b.maxY(),z,planks,AIR,false);
        for(int x=b.minX();x<=b.maxX();x++)for(int z=b.minZ();z<=b.maxZ();z++)plank(x,b.minY()-1,z);
    }
    private void room(StructureStarts.Piece piece) {
        var b=bounds;
        box(b.minX(),b.minY()+1,b.minZ(),b.maxX(),Math.min(b.minY()+3,b.maxY()),b.maxZ(),AIR,AIR,false);
        if(piece.extra().get("Entrances") instanceof ListTag entrances)for(Tag item:entrances.elements()) {
            if(item instanceof IntArrayTag array) {
                int[] v=array.value();
                if(v.length==6)box(v[0],v[4]-2,v[2],v[3],v[4],v[5],AIR,AIR,false);
            }
        }
        int x0=b.minX(),y0=b.minY()+4,z0=b.minZ(),x1=b.maxX(),y1=b.maxY(),z1=b.maxZ();
        float dx=x1-x0+1,dy=y1-y0+1,dz=z1-z0+1,cx=x0+dx/2,cz=z0+dz/2;
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++) {
            float ny=(y-y0)/dy,nx=(x-cx)/(dx*.5f),nz=(z-cz)/(dz*.5f);
            if(nx*nx+ny*ny+nz*nz<=1.05f)put(AIR,x,y,z);
        }
    }
}
