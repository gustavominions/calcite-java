package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.Map;

/** Nether fortress bridges, rooms, corridors and their persistent markers. */
final class FortressPlacement {
    static boolean supports(String id) {
        return switch(id) {
            case "minecraft:nebcr","minecraft:nestart","minecraft:nebef","minecraft:nebs","minecraft:neccs",
                 "minecraft:nectb","minecraft:nece","minecraft:nescsc","minecraft:nesclt","minecraft:nescrt",
                 "minecraft:nesc","minecraft:necsr","minecraft:nemt","minecraft:nerc","minecraft:nesr" -> true;
            default -> false;
        };
    }
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static final int BRICK=state("nether_bricks"),AIR=state("air"),FENCE=state("nether_brick_fence"),
            STAIRS=state("nether_brick_stairs");
    private static int joined(String... sides) {
        int state=FENCE;
        for(String side:sides)state=FeatureFacts.property(state,side,"true");
        return state;
    }
    private static final int NS=joined("north","south"),WE=joined("west","east");
    private final FeatureRegion region;
    private final StructurePainter p;
    private final ScatteredStructurePlacement chests;
    FortressPlacement(FeatureRegion region,FeatureFacts facts,int cx,int cz) {
        this.region=region;p=new StructurePainter(region,cx,cz);chests=new ScatteredStructurePlacement(region,facts,cx,cz);
    }
    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        p.frame(piece);
        switch(piece.id()) {
            case "minecraft:nebcr","minecraft:nestart" -> bridgeCrossing();
            case "minecraft:nebef" -> bridgeEnd(integer(piece,"Seed"));
            case "minecraft:nebs" -> bridgeStraight();
            case "minecraft:neccs" -> stairs();
            case "minecraft:nectb" -> balcony();
            case "minecraft:nece" -> entrance();
            case "minecraft:nescsc" -> smallStairs();
            case "minecraft:nesclt","minecraft:nescrt" -> {
                boolean chest=flag(piece,"Chest");
                boolean left=piece.id().equals("minecraft:nesclt");
                boolean stillNeedsChest=turn(left,chest,random);
                if(stillNeedsChest!=chest)return with(piece,"Chest",stillNeedsChest);
            }
            case "minecraft:nesc" -> smallCrossing();
            case "minecraft:necsr" -> stalkRoom();
            case "minecraft:nemt" -> {
                boolean placed=throne(flag(piece,"Mob"));
                return with(piece,"Mob",placed);
            }
            case "minecraft:nerc" -> largeCrossing();
            case "minecraft:nesr" -> largeRoom();
            default -> throw new IllegalArgumentException("unknown fortress piece "+piece.id());
        }
        return piece;
    }
    private static int integer(StructureStarts.Piece p,String key){return p.extra().get(key) instanceof IntTag n?n.value():0;}
    private static boolean flag(StructureStarts.Piece p,String key){return p.extra().get(key) instanceof ByteTag n&&n.value()!=0;}
    private static StructureStarts.Piece with(StructureStarts.Piece p,String key,boolean value) {
        var data=new LinkedHashMap<String,Tag>(p.extra());data.put(key,new ByteTag((byte)(value?1:0)));
        return new StructureStarts.Piece(p.id(),p.box(),p.direction(),p.depth(),Map.copyOf(data));
    }
    private void fill(int x0,int x1,int z0,int z1) {
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)p.fillDown(BRICK,x,-1,z);
    }
    private void bridgeCrossing() {
        p.boxes(BRICK,7,3,0,11,4,18,0,3,7,18,4,11);
        p.boxes(AIR,8,5,0,10,7,18,0,5,8,18,7,10);
        p.boxes(BRICK,7,5,0,7,5,7,7,5,11,7,5,18,11,5,0,11,5,7,11,5,11,11,5,18,
                0,5,7,7,5,7,11,5,7,18,5,7,0,5,11,7,5,11,11,5,11,18,5,11,
                7,2,0,11,2,5,7,2,13,11,2,18,7,0,0,11,1,3,7,0,15,11,1,18);
        for(int x=7;x<12;x++)for(int z=0;z<3;z++){p.fillDown(BRICK,x,-1,z);p.fillDown(BRICK,x,-1,18-z);}
        p.boxes(BRICK,0,2,7,5,2,11,13,2,7,18,2,11,0,0,7,3,1,11,15,0,7,18,1,11);
        for(int x=0;x<3;x++)for(int z=7;z<12;z++){p.fillDown(BRICK,x,-1,z);p.fillDown(BRICK,18-x,-1,z);}
    }
    private void bridgeEnd(int seed) {
        var r=WorldgenRandom.legacy(seed);
        for(int x=0;x<5;x++)for(int y=3;y<5;y++)p.boxes(BRICK,x,y,0,x,y,r.nextInt(8));
        int z=r.nextInt(8);p.boxes(BRICK,0,5,0,0,5,z);
        z=r.nextInt(8);p.boxes(BRICK,4,5,0,4,5,z);
        for(int x=0;x<5;x++)p.boxes(BRICK,x,2,0,x,2,r.nextInt(5));
        for(int x=0;x<5;x++)for(int y=0;y<2;y++)p.boxes(BRICK,x,y,0,x,y,r.nextInt(3));
    }
    private void bridgeStraight() {
        p.boxes(BRICK,0,3,0,4,4,18);
        p.boxes(AIR,1,5,0,3,7,18);
        p.boxes(BRICK,0,5,0,0,5,18,4,5,0,4,5,18,0,2,0,4,2,5,0,2,13,4,2,18,0,0,0,4,1,3,0,0,15,4,1,18);
        for(int x=0;x<5;x++)for(int z=0;z<3;z++){p.fillDown(BRICK,x,-1,z);p.fillDown(BRICK,x,-1,18-z);}
        p.boxes(joined("north","south","east"),0,1,1,0,4,1,0,3,4,0,4,4,0,3,14,0,4,14,0,1,17,0,4,17);
        p.boxes(joined("north","south","west"),4,1,1,4,4,1,4,3,4,4,4,4,4,3,14,4,4,14,4,1,17,4,4,17);
    }
    private void stairs() {
        int south=FeatureFacts.property(STAIRS,"facing","south");
        for(int z=0;z<10;z++) {
            int floor=Math.max(1,7-z),roof=Math.min(13,Math.max(floor+5,14-z));
            p.boxes(BRICK,0,0,z,4,floor,z);p.boxes(AIR,1,floor+1,z,3,roof-1,z);
            if(z<=6)p.blocks(south,1,floor+1,z,2,floor+1,z,3,floor+1,z);
            p.boxes(BRICK,0,roof,z,4,roof,z,0,floor+1,z,0,roof-1,z,4,floor+1,z,4,roof-1,z);
            if((z&1)==0)p.boxes(NS,0,floor+2,z,0,floor+3,z,4,floor+2,z,4,floor+3,z);
            fill(0,4,z,z);
        }
    }
    private void smallStairs() {
        p.boxes(BRICK,0,0,0,4,1,4);p.boxes(AIR,0,2,0,4,5,4);
        p.boxes(BRICK,0,2,0,0,5,0,4,2,0,4,5,0,0,2,4,0,5,4,4,2,4,4,5,4);
        p.boxes(BRICK,0,6,0,4,6,4);fill(0,4,0,4);
    }
    private void smallCrossing() {
        p.boxes(BRICK,0,0,0,4,1,4);
        p.boxes(AIR,0,2,0,4,5,4);
        p.boxes(BRICK,0,2,0,0,5,4,4,2,0,4,5,4);
        p.boxes(NS,0,3,1,0,4,1,0,3,3,0,4,3,4,3,1,4,4,1,4,3,3,4,4,3);
        p.boxes(BRICK,0,6,0,4,6,4);fill(0,4,0,4);
    }
    private boolean turn(boolean left,boolean chest,WorldgenRandom random) {
        p.boxes(BRICK,0,0,0,4,1,4);p.boxes(AIR,0,2,0,4,5,4);
        if(left) {
            p.boxes(BRICK,4,2,0,4,5,4);
            p.boxes(NS,4,3,1,4,4,1,4,3,3,4,4,3);
            p.boxes(BRICK,0,2,0,0,5,0,0,2,4,3,5,4);
        } else {
            p.boxes(BRICK,0,2,0,0,5,4);
            p.boxes(NS,0,3,1,0,4,1,0,3,3,0,4,3);
            p.boxes(BRICK,4,2,0,4,5,0,1,2,4,4,5,4);
        }
        p.boxes(WE,1,3,4,1,4,4,3,3,4,3,4,4);
        var at=p.pos(left?3:1,2,3);
        if(chest&&p.inside(at)){chests.chest(at,random,"minecraft:chests/nether_bridge");chest=false;}
        p.boxes(BRICK,0,6,0,4,6,4);fill(0,4,0,4);
        return chest;
    }
    private void balcony() {
        p.boxes(BRICK,0,0,0,8,1,8);p.boxes(AIR,0,2,0,8,5,8);
        p.boxes(BRICK,0,6,0,8,6,5,0,2,0,2,5,0,6,2,0,8,5,0);
        p.boxes(WE,1,3,0,1,4,0,7,3,0,7,4,0);
        p.boxes(BRICK,0,2,4,8,2,8);p.boxes(AIR,1,1,4,2,2,4,6,1,4,7,2,4);
        p.boxes(WE,1,3,8,7,3,8);p.put(joined("east","south"),0,3,8);p.put(joined("south","west"),8,3,8);
        p.boxes(NS,0,3,6,0,3,7,8,3,6,8,3,7);
        p.boxes(BRICK,0,3,4,0,5,5,8,3,4,8,5,5,1,3,5,2,5,5,6,3,5,7,5,5);
        p.boxes(WE,1,4,5,1,5,5,7,4,5,7,5,5);fill(0,8,0,5);
    }
    private void hall() {
        p.boxes(BRICK,0,3,0,12,4,12);p.boxes(AIR,0,5,0,12,13,12);
        p.boxes(BRICK,0,5,0,1,12,12,11,5,0,12,12,12,2,5,11,4,12,12,8,5,11,10,12,12,
                5,9,11,7,12,12,2,5,0,4,12,1,8,5,0,10,12,1,5,9,0,7,12,1,2,11,2,10,12,10);
    }
    private void battlements() {
        for(int i=1;i<=11;i+=2) {
            p.boxes(WE,i,10,0,i,11,0,i,10,12,i,11,12);
            p.boxes(NS,0,10,i,0,11,i,12,10,i,12,11,i);
            p.blocks(BRICK,i,13,0,i,13,12,0,13,i,12,13,i);
            if(i!=11){p.blocks(WE,i+1,13,0,i+1,13,12);p.blocks(NS,0,13,i+1,12,13,i+1);}
        }
        p.put(joined("north","east"),0,13,0);p.put(joined("east","south"),0,13,12);
        p.put(joined("south","west"),12,13,12);p.put(joined("north","west"),12,13,0);
    }
    private void footing() {
        p.boxes(BRICK,4,2,0,8,2,12,0,2,4,12,2,8,4,0,0,8,1,3,4,0,9,8,1,12,0,0,4,3,1,8,9,0,4,12,1,8);
        for(int x=4;x<9;x++)for(int z=0;z<3;z++){p.fillDown(BRICK,x,-1,z);p.fillDown(BRICK,x,-1,12-z);}
        for(int x=0;x<3;x++)for(int z=4;z<9;z++){p.fillDown(BRICK,x,-1,z);p.fillDown(BRICK,12-x,-1,z);}
    }
    private void entrance() {
        hall();p.boxes(FENCE,5,8,0,7,8,0);battlements();
        for(int z=3;z<=9;z+=2) {
            p.boxes(joined("north","south","west"),1,7,z,1,8,z);
            p.boxes(joined("north","south","east"),11,7,z,11,8,z);
        }
        footing();p.boxes(BRICK,5,5,5,7,5,7);p.boxes(AIR,6,1,6,6,4,6);
        p.put(BRICK,6,0,6);p.put(state("lava"),6,5,6);
    }
    private void largeCrossing() {
        p.boxes(BRICK,0,0,0,6,1,6);p.boxes(AIR,0,2,0,6,7,6);
        p.boxes(BRICK,0,2,0,1,6,0,0,2,6,1,6,6,5,2,0,6,6,0,5,2,6,6,6,6,
                0,2,0,0,6,1,0,2,5,0,6,6,6,2,0,6,6,1,6,2,5,6,6,6,2,6,0,4,6,0);
        p.boxes(WE,2,5,0,4,5,0);p.boxes(BRICK,2,6,6,4,6,6);p.boxes(WE,2,5,6,4,5,6);
        p.boxes(BRICK,0,6,2,0,6,4);p.boxes(NS,0,5,2,0,5,4);
        p.boxes(BRICK,6,6,2,6,6,4);p.boxes(NS,6,5,2,6,5,4);fill(0,6,0,6);
    }
    private void largeRoom() {
        p.boxes(BRICK,0,0,0,6,1,6);p.boxes(AIR,0,2,0,6,10,6);
        p.boxes(BRICK,0,2,0,1,8,0,5,2,0,6,8,0,0,2,1,0,8,6,6,2,1,6,8,6,1,2,6,5,8,6);
        p.boxes(NS,0,3,2,0,5,4,6,3,2,6,5,2,6,3,4,6,5,4);
        p.put(BRICK,5,2,5);
        p.boxes(BRICK,4,2,5,4,3,5,3,2,5,3,4,5,2,2,5,2,5,5,1,2,5,1,6,5,1,7,1,5,7,4);
        p.boxes(AIR,6,8,2,6,8,4);p.boxes(BRICK,2,6,0,4,8,0);p.boxes(WE,2,5,0,4,5,0);fill(0,6,0,6);
    }
    private void stalkRoom() {
        hall();battlements();
        for(int z=3;z<=9;z+=2) {
            p.boxes(joined("north","south","west"),1,7,z,1,8,z);
            p.boxes(joined("north","south","east"),11,7,z,11,8,z);
        }
        int north=FeatureFacts.property(STAIRS,"facing","north");
        for(int i=0;i<7;i++) {
            int z=i+4;
            for(int x=5;x<8;x++)p.put(north,x,5+i,z);
            if(z>=5&&z<=8)p.boxes(BRICK,5,5,z,7,i+4,z);
            else if(z>=9&&z<=10)p.boxes(BRICK,5,8,z,7,i+4,z);
            if(i>=1)p.boxes(AIR,5,6+i,z,7,9+i,z);
        }
        for(int x=5;x<8;x++)p.put(north,x,12,11);
        p.boxes(joined("north","south","east"),5,6,7,5,7,7);
        p.boxes(joined("north","south","west"),7,6,7,7,7,7);
        p.boxes(AIR,5,13,12,7,13,12);
        p.boxes(BRICK,2,5,2,3,5,3,2,5,9,3,5,10,2,5,4,2,5,8,9,5,2,10,5,3,9,5,9,10,5,10,10,5,4,10,5,8);
        int east=FeatureFacts.property(STAIRS,"facing","east"),west=FeatureFacts.property(STAIRS,"facing","west");
        p.blocks(west,4,5,2,4,5,3,4,5,9,4,5,10);p.blocks(east,8,5,2,8,5,3,8,5,9,8,5,10);
        p.boxes(state("soul_sand"),3,4,4,4,4,8,8,4,4,9,4,8);
        p.boxes(state("nether_wart"),3,5,4,4,5,8,8,5,4,9,5,8);footing();
    }
    private boolean throne(boolean placed) {
        p.boxes(AIR,0,2,0,6,7,7);
        p.boxes(BRICK,1,0,0,5,1,7,1,2,1,5,2,7,1,3,2,5,3,7,1,4,3,5,4,7,
                1,2,0,1,4,2,5,2,0,5,4,2,1,5,2,1,5,3,5,5,2,5,5,3,
                0,5,3,0,5,8,6,5,3,6,5,8,1,5,8,5,5,8);
        p.put(joined("west"),1,6,3);p.put(joined("east"),5,6,3);
        p.put(joined("north","east"),0,6,3);p.put(joined("north","west"),6,6,3);
        p.boxes(NS,0,6,4,0,6,7,6,6,4,6,6,7);
        p.put(joined("east","south"),0,6,8);p.put(joined("south","west"),6,6,8);
        p.boxes(WE,1,6,8,5,6,8);p.put(joined("east"),1,7,8);
        p.boxes(WE,2,7,8,4,7,8);p.put(joined("west"),5,7,8);
        p.put(joined("east"),2,8,8);p.put(WE,3,8,8);p.put(joined("west"),4,8,8);
        var at=p.pos(3,5,5);
        if(!placed&&p.inside(at)){region.set(at,state("spawner"),2);region.spawner(at,"minecraft:blaze");placed=true;}
        fill(0,6,0,6);return placed;
    }
}
