package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.Map;

/** Stronghold rooms, corridors, doors and portal frames. */
final class StrongholdPlacement {
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static int prop(int state,String key,String value){return FeatureFacts.property(state,key,value);}
    private static int facing(int state,String value){return prop(state,"facing",value);}
    private static final int BRICK=state("stone_bricks"),AIR=state("cave_air"),SLAB=state("smooth_stone_slab"),
            BARS=state("iron_bars"),TORCH=state("wall_torch"),CRACKED=state("cracked_stone_bricks"),
            MOSS=state("mossy_stone_bricks"),INFESTED=state("infested_stone_bricks");
    private final FeatureRegion region;
    private final StructurePainter p;
    private final ScatteredStructurePlacement chests;
    private StructureStarts.Piece piece;
    private WorldgenRandom random;
    StrongholdPlacement(FeatureRegion region,FeatureFacts facts,int cx,int cz) {
        this.region=region;p=new StructurePainter(region,cx,cz);
        chests=new ScatteredStructurePlacement(region,facts,cx,cz);
    }
    static boolean supports(String id) {
        return switch(id) {
            case "minecraft:shs","minecraft:shph","minecraft:shlt","minecraft:shrt","minecraft:shrc",
                 "minecraft:shssd","minecraft:shsd","minecraft:sh5c","minecraft:shcc","minecraft:shli",
                 "minecraft:shpr","minecraft:shfc","minecraft:shstart" -> true;
            default -> false;
        };
    }
    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        this.piece=piece;this.random=random;p.frame(piece);
        String door=text("EntryDoor");
        switch(piece.id()) {
            case "minecraft:shstart","minecraft:shsd" -> stairsDown(door);
            case "minecraft:shs" -> straight(door);
            case "minecraft:shph" -> prison(door);
            case "minecraft:shlt","minecraft:shrt" -> turn(door,piece.id().equals("minecraft:shlt"));
            case "minecraft:shrc" -> crossing(door,integer("Type"));
            case "minecraft:shssd" -> straightStairs(door);
            case "minecraft:sh5c" -> five(door);
            case "minecraft:shcc" -> corridor(door);
            case "minecraft:shli" -> library(door,flag("Tall"));
            case "minecraft:shpr" -> {return with("Mob",portal(flag("Mob")));}
            case "minecraft:shfc" -> filler(integer("Steps"));
            default -> throw new IllegalArgumentException("unknown stronghold piece");
        }
        if(piece.id().equals("minecraft:shcc")&&!flag("Chest")&&p.inside(p.pos(3,2,3)))return with("Chest",true);
        return piece;
    }
    private int integer(String key){return piece.extra().get(key) instanceof IntTag n?n.value():0;}
    private boolean flag(String key){return piece.extra().get(key) instanceof ByteTag n&&n.value()!=0;}
    private String text(String key){return piece.extra().get(key) instanceof StringTag s?s.value():"";}
    private StructureStarts.Piece with(String key,boolean value) {
        var data=new LinkedHashMap<String,Tag>(piece.extra());data.put(key,new ByteTag((byte)(value?1:0)));
        return new StructureStarts.Piece(piece.id(),piece.box(),piece.direction(),piece.depth(),Map.copyOf(data));
    }
    private void select(int x0,int y0,int z0,int x1,int y1,int z1,boolean skipAir) {
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++) {
            if(skipAir&&ChunkProperties.vanilla26_4_1().air(p.get(x,y,z)))continue;
            boolean edge=y==y0||y==y1||x==x0||x==x1||z==z0||z==z1;
            int s=AIR;
            if(edge) {
                float v=random.nextFloat();s=v<.2f?CRACKED:v<.5f?MOSS:v<.55f?INFESTED:BRICK;
            }
            p.put(s,x,y,z);
        }
    }
    private static int bars(String... sides) {
        int s=BARS;for(String side:sides)s=prop(s,side,"true");return s;
    }
    private void door(String kind,int x,int y,int z) {
        if(kind.equals("WOOD_DOOR")||kind.equals("IRON_DOOR")) {
            p.blocks(BRICK,x,y,z,x,y+1,z,x,y+2,z,x+1,y+2,z,x+2,y+2,z,x+2,y+1,z,x+2,y,z);
            int lower=state(kind.equals("WOOD_DOOR")?"oak_door":"iron_door");
            p.put(lower,x+1,y,z);p.put(prop(lower,"half","upper"),x+1,y+1,z);
            if(kind.equals("IRON_DOOR")) {
                int button=state("stone_button");
                p.put(facing(button,"north"),x+2,y+1,z+1);p.put(facing(button,"south"),x+2,y+1,z-1);
            }
        } else if(kind.equals("GRATES")) {
            p.blocks(AIR,x+1,y,z,x+1,y+1,z);
            p.blocks(bars("west"),x,y,z,x,y+1,z);
            p.blocks(bars("east","west"),x,y+2,z,x+1,y+2,z,x+2,y+2,z);
            p.blocks(bars("east"),x+2,y+1,z,x+2,y,z);
        } else p.boxes(AIR,x,y,z,x+2,y+2,z);
    }
    private void straight(String door) {
        select(0,0,0,4,4,6,true);door(door,1,1,0);door("OPENING",1,1,6);
        for(int z:new int[]{1,5}) {
            if(random.nextFloat()<.1f)p.put(facing(TORCH,"east"),1,2,z);
            if(random.nextFloat()<.1f)p.put(facing(TORCH,"west"),3,2,z);
        }
        if(flag("Left"))p.boxes(AIR,0,1,2,0,3,4);
        if(flag("Right"))p.boxes(AIR,4,1,2,4,3,4);
    }
    private void turn(String door,boolean left) {
        select(0,0,0,4,4,4,true);door(door,1,1,0);
        boolean turned=piece.direction()!=2&&piece.direction()!=3;
        int x=turned==left?4:0;p.boxes(AIR,x,1,1,x,3,3);
    }
    private void stairsDown(String door) {
        select(0,0,0,4,10,4,true);door(door,1,7,0);door("OPENING",1,1,4);
        p.blocks(BRICK,2,6,1,1,5,1);p.put(SLAB,1,6,1);
        p.blocks(BRICK,1,5,2,1,4,3);p.put(SLAB,1,5,3);
        p.blocks(BRICK,2,4,3,3,3,3);p.put(SLAB,3,4,3);
        p.blocks(BRICK,3,3,2,3,2,1);p.put(SLAB,3,3,1);
        p.blocks(BRICK,2,2,1,1,1,1);p.put(SLAB,1,2,1);p.put(BRICK,1,1,2);p.put(SLAB,1,1,3);
    }
    private void straightStairs(String door) {
        select(0,0,0,4,10,7,true);door(door,1,7,0);door("OPENING",1,1,7);
        int stairs=facing(state("cobblestone_stairs"),"south");
        for(int i=0;i<6;i++)for(int x=1;x<=3;x++) {
            p.put(stairs,x,6-i,1+i);if(i<5)p.put(BRICK,x,5-i,1+i);
        }
    }
    private void prison(String door) {
        select(0,0,0,8,4,10,true);door(door,1,1,0);p.boxes(AIR,1,1,10,3,3,10);
        for(int z:new int[]{1,3,7,9})select(4,1,z,4,3,z,false);
        int ns=bars("north","south"),nse=bars("north","south","east"),we=bars("west","east");
        for(int y=1;y<4;y++) {
            p.put(ns,4,y,4);p.put(nse,4,y,5);p.put(ns,4,y,6);
            p.blocks(we,5,y,5,6,y,5,7,y,5);
        }
        p.blocks(ns,4,3,2,4,3,8);
        int bottom=facing(state("iron_door"),"west"),top=prop(bottom,"half","upper");
        p.put(bottom,4,1,2);p.put(top,4,2,2);p.put(bottom,4,1,8);p.put(top,4,2,8);
    }
    private void corridor(String door) {
        select(0,0,0,4,4,6,true);door(door,1,1,0);door("OPENING",1,1,6);
        p.boxes(BRICK,3,1,2,3,1,4);
        p.blocks(state("stone_brick_slab"),3,1,1,3,1,5,3,2,2,3,2,4,2,1,2,2,1,3,2,1,4);
        if(!flag("Chest"))chest(3,2,3,"stronghold_corridor");
    }
    private void chest(int x,int y,int z,String table) {
        chests.chest(p.pos(x,y,z),random,"minecraft:chests/"+table);
    }
    private void filler(int steps) {
        for(int i=0;i<steps;i++) {
            for(int x=0;x<5;x++)p.put(BRICK,x,0,i);
            for(int y=1;y<4;y++){p.put(BRICK,0,y,i);for(int x=1;x<4;x++)p.put(AIR,x,y,i);p.put(BRICK,4,y,i);}
            for(int x=0;x<5;x++)p.put(BRICK,x,4,i);
        }
    }
    private static int joined(int block,String... sides) {
        for(String side:sides)block=prop(block,side,"true");
        return block;
    }
    private void crossing(String door,int kind) {
        select(0,0,0,10,6,10,true);door(door,4,1,0);
        p.boxes(AIR,4,1,10,6,3,10,0,1,4,0,3,6,10,1,4,10,3,6);
        if(kind==0) {
            p.blocks(BRICK,5,1,5,5,2,5,5,3,5);
            p.blocks(facing(TORCH,"west"),4,3,5);p.blocks(facing(TORCH,"east"),6,3,5);
            p.blocks(facing(TORCH,"south"),5,3,4);p.blocks(facing(TORCH,"north"),5,3,6);
            p.blocks(SLAB,4,1,4,4,1,5,4,1,6,6,1,4,6,1,5,6,1,6,5,1,4,5,1,6);
        } else if(kind==1) {
            for(int i=0;i<5;i++)p.blocks(BRICK,3,1,3+i,7,1,3+i,3+i,1,3,3+i,1,7);
            p.blocks(BRICK,5,1,5,5,2,5,5,3,5);p.put(state("water"),5,4,5);
        } else if(kind==2) {
            int cobble=state("cobblestone"),planks=state("oak_planks");
            for(int z=1;z<10;z++)p.blocks(cobble,1,3,z,9,3,z);
            for(int x=1;x<10;x++)p.blocks(cobble,x,3,1,x,3,9);
            p.blocks(cobble,5,1,4,5,1,6,5,3,4,5,3,6,4,1,5,6,1,5,4,3,5,6,3,5);
            for(int y=1;y<4;y++)p.blocks(cobble,4,y,4,6,y,4,4,y,6,6,y,6);
            p.put(TORCH,5,3,5);
            for(int z=2;z<9;z++) {
                p.blocks(planks,2,3,z,3,3,z);
                if(z<=3||z>=7)p.blocks(planks,4,3,z,5,3,z,6,3,z);
                p.blocks(planks,7,3,z,8,3,z);
            }
            p.boxes(facing(state("ladder"),"west"),9,1,3,9,3,3);
            chest(3,4,8,"stronghold_crossing");
        }
    }
    private void five(String door) {
        select(0,0,0,9,8,10,true);door(door,4,3,0);
        if(flag("leftLow"))p.boxes(AIR,0,3,1,0,5,3);
        if(flag("rightLow"))p.boxes(AIR,9,3,1,9,5,3);
        if(flag("leftHigh"))p.boxes(AIR,0,5,7,0,7,9);
        if(flag("rightHigh"))p.boxes(AIR,9,5,7,9,7,9);
        p.boxes(AIR,5,1,10,7,3,10);
        select(1,2,1,8,2,6,false);select(4,1,5,4,4,9,false);select(8,1,5,8,4,9,false);
        select(1,4,7,3,4,9,false);select(1,3,5,3,3,6,false);
        p.blocks(SLAB,1,3,4,2,3,4,3,3,4,1,4,6,2,4,6,3,4,6);
        select(5,1,7,7,1,8,false);
        p.boxes(SLAB,5,1,9,7,1,9,5,2,7,7,2,7,4,5,7,4,5,9,8,5,7,8,5,9);
        p.boxes(prop(SLAB,"type","double"),5,5,7,7,5,9);
        p.put(facing(TORCH,"south"),6,5,6);
    }
    private void library(String door,boolean tall) {
        select(0,0,0,13,tall?10:5,14,true);door(door,4,1,0);
        int web=state("cobweb"),planks=state("oak_planks"),shelf=state("bookshelf");
        for(int y=1;y<=4;y++)for(int x=2;x<=11;x++)for(int z=1;z<=13;z++)
            if(random.nextFloat()<.07f)p.put(web,x,y,z);
        for(int d=1;d<14;d++) {
            int s=(d-1)%4==0?planks:shelf;
            p.boxes(s,1,1,d,1,4,d,12,1,d,12,4,d);
            if(s==planks){p.put(facing(TORCH,"east"),2,3,d);p.put(facing(TORCH,"west"),11,3,d);}
            if(tall)p.boxes(s,1,6,d,1,9,d,12,6,d,12,9,d);
        }
        for(int d=3;d<12;d+=2)p.boxes(shelf,3,1,d,4,3,d,6,1,d,7,3,d,9,1,d,10,3,d);
        if(tall) {
            p.boxes(planks,1,5,1,3,5,13,10,5,1,12,5,13,4,5,1,9,5,2,4,5,12,9,5,13);
            p.blocks(planks,9,5,11,8,5,11,9,5,10);
            int fence=state("oak_fence"),ns=joined(fence,"north","south"),we=joined(fence,"west","east");
            p.boxes(ns,3,6,3,3,6,11,10,6,3,10,6,9);
            p.boxes(we,4,6,2,9,6,2,4,6,12,7,6,12);
            p.put(joined(fence,"north","east"),3,6,2);
            p.put(joined(fence,"east","south"),3,6,12);
            p.put(joined(fence,"north","west"),10,6,2);
            for(int i=0;i<3;i++) {
                p.put(joined(fence,"south","west"),8+i,6,12-i);
                if(i!=2)p.put(joined(fence,"north","east"),8+i,6,11-i);
            }
            p.boxes(facing(state("ladder"),"south"),10,1,13,10,7,13);
            int e=joined(fence,"east"),w=joined(fence,"west");
            p.put(e,6,9,7);p.put(w,7,9,7);p.put(e,6,8,7);p.put(w,7,8,7);
            p.blocks(joined(fence,"north","east","south","west"),6,7,7,7,7,7);
            p.put(e,5,7,7);p.put(w,8,7,7);
            p.put(joined(fence,"north","east"),6,7,6);p.put(joined(fence,"east","south"),6,7,8);
            p.put(joined(fence,"north","west"),7,7,6);p.put(joined(fence,"south","west"),7,7,8);
            p.blocks(state("torch"),5,8,7,8,8,7,6,8,6,6,8,8,7,8,6,7,8,8);
        }
        chest(3,3,5,"stronghold_library");
        if(tall){p.put(AIR,12,9,1);chest(12,8,1,"stronghold_library");}
    }
    private boolean portal(boolean placed) {
        select(0,0,0,10,7,15,false);door("GRATES",4,1,0);
        select(1,6,1,1,6,14,false);select(9,6,1,9,6,14,false);
        select(2,6,1,8,6,2,false);select(2,6,14,8,6,14,false);
        select(1,1,1,2,1,4,false);select(8,1,1,9,1,4,false);
        p.boxes(state("lava"),1,1,1,1,1,3,9,1,1,9,1,3);
        select(3,1,8,7,1,12,false);p.boxes(state("lava"),4,1,9,6,1,11);
        for(int z=3;z<14;z+=2)p.boxes(bars("north","south"),0,3,z,0,4,z,10,3,z,10,4,z);
        for(int x=2;x<9;x+=2)p.boxes(bars("west","east"),x,3,15,x,4,15);
        select(4,1,5,6,1,7,false);select(4,2,6,6,2,7,false);select(4,3,7,6,3,7,false);
        for(int x=4;x<7;x++)p.blocks(facing(state("stone_brick_stairs"),"north"),x,1,4,x,2,5,x,3,6);
        boolean[] eyes=new boolean[12];boolean all=true;
        for(int i=0;i<12;i++){eyes[i]=random.nextFloat()>.9f;all&=eyes[i];}
        int index=0,frame=state("end_portal_frame");
        for(String direction:new String[]{"north","south","east","west"})for(int i=0;i<3;i++) {
            int x=direction.equals("east")?3:direction.equals("west")?7:4+i;
            int z=direction.equals("north")?8:direction.equals("south")?12:9+i;
            p.put(prop(facing(frame,direction),"eye",Boolean.toString(eyes[index++])),x,3,z);
        }
        if(all)p.boxes(state("end_portal"),4,3,9,6,3,11);
        var at=p.pos(5,3,6);
        if(!placed&&p.inside(at)) {p.put(state("spawner"),5,3,6);region.spawner(at,"minecraft:silverfish");return true;}
        return placed;
    }
}
