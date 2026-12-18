package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.MansionGrid.Grid;
import calcite.world.StructureStarts.Piece;
import static calcite.world.StructureGeometry.*;
import static calcite.world.MansionGrid.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** The exact outer walls, roof details, corridors and room templates of a generated mansion. */
final class MansionStarts {
    private static final int UP=1;
    private static final String[] ROT={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final String[] MIRROR={"NONE","LEFT_RIGHT","FRONT_BACK"};
    private static final int SX=EX+1,SY=EY+1;
    record Pos(int x,int y,int z) {
        Pos toward(int d,int n) { return new Pos(x+dx(d)*n,y,z+dz(d)*n); }
        Pos up(int dy) { return new Pos(x,y+dy,z); }
        Pos shift(int rotation,int east,int south) {
            return toward(rotate(EAST,rotation),east).toward(rotate(SOUTH,rotation),south);
        }
    }
    private record Spec(String name,Pos pos,int rotation,int mirror) {}
    private static final class Walker {
        Pos at; int rotation; final String wall;
        Walker(Pos at,int rotation,String wall) { this.at=at; this.rotation=rotation; this.wall=wall; }
    }

    private final WorldgenRandom r;
    private final MansionGrid plan;
    private final List<Spec> specs=new ArrayList<>();
    private MansionStarts(WorldgenRandom random) { r=random; plan=new MansionGrid(r); }

    static List<Piece> generate(int x,int z,WorldgenRandom random,StructureStarts world,Set<String> allowed) {
        x+=7; z+=7;
        if(!world.potential(x,z,allowed)) return List.of();
        int rot=random.nextInt(4),ox=(rot==1||rot==2)?-5:5,oz=(rot==2||rot==3)?-5:5;
        int y=world.lowest(x,z,ox,oz);
        if(y<60||!world.valid(x,y,z,allowed)) return List.of();
        var generation=new MansionStarts(random);
        generation.layout(new Pos(x,y,z),rot);
        var pieces=new ArrayList<Piece>();
        for(var s:generation.specs) {
            var tag=new LinkedHashMap<String,Tag>();
            tag.put("Rot",new StringTag(ROT[s.rotation])); tag.put("Mi",new StringTag(MIRROR[s.mirror]));
            var p=world.template("minecraft:wmp","minecraft:woodland_mansion/"+s.name,s.pos.x,s.pos.y,s.pos.z,
                    s.rotation,s.mirror,0,0,tag);
            var data=new LinkedHashMap<>(p.extra());
            data.put("Template",new StringTag(s.name));
            pieces.add(new Piece(p.id(),p.box(),p.direction(),p.depth(),data));
        }
        return List.copyOf(pieces);
    }

    private void add(String name,Pos location,int rot) { add(name,location,rot,0); }
    private void add(String name,Pos location,int rot,int mirror) { specs.add(new Spec(name,location,rot&3,mirror)); }
    private static Pos cell(Pos p,int rotation,int x,int y) { return p.shift(rotation,(x-SX)*8,8+(y-SY)*8); }

    private void layout(Pos origin,int rotation) {
        var lower=new Walker(origin,rotation,"wall_flat");
        add("entrance",origin.shift(rotation,-9,0),rotation);
        lower.at=origin.shift(rotation,0,16);
        var second=new Walker(lower.at.up(8),rotation,"wall_window");
        outer(lower,plan.base,SX,SY,SX,EY);
        outer(second,plan.base,SX,SY,SX,EY);
        var third=new Walker(lower.at.up(19),lower.rotation,"wall_window");
        boolean found=false;
        for(int y=0;y<SIZE&&!found;y++) for(int x=SIZE-1;x>=0;x--) if(plan.third.house(x,y)) {
            third.at=cell(third.at,rotation,x,y);
            wall(third);
            outer(third,plan.third,x,y,x,y);
            found=true; break;
        }
        roof(origin.up(16),rotation,plan.base,plan.third);
        roof(origin.up(27),rotation,plan.third,null);
        for(int floor=0;floor<3;floor++) floor(origin,rotation,floor);
    }

    private void outer(Walker data,Grid grid,int x,int y,int endX,int endY) {
        int heading=SOUTH;
        for(int bound=0;bound<2048;bound++) {
            int dx=dx(heading),dz=dz(heading),counter=ccw(heading);
            if(!grid.house(x+dx,y+dz)) {
                data.at=data.at.shift(data.rotation,0,-1);
                add("wall_corner",data.at,data.rotation);
                data.at=data.at.shift(data.rotation,6,-7);
                data.rotation=(data.rotation+1)&3; heading=cw(heading);
                if(x!=endX||y!=endY||heading!=SOUTH) wall(data);
            } else if(grid.house(x+dx+dx(counter),y+dz+dz(counter))) {
                data.at=data.at.shift(data.rotation,8,6);
                data.rotation=(data.rotation+3)&3;
                x+=dx; y+=dz; heading=counter;
            } else {
                x+=dx; y+=dz;
                if(x!=endX||y!=endY||heading!=SOUTH) wall(data);
            }
            if(x==endX&&y==endY&&heading==SOUTH) return;
        }
        throw new IllegalStateException("mansion outer wall did not close");
    }

    private void wall(Walker data) {
        add(data.wall,data.at.shift(data.rotation,7,0),data.rotation);
        data.at=data.at.shift(data.rotation,0,8);
    }

    private void floor(Pos origin,int rot,int floor) {
        var atFloor=origin.up(8*floor+(floor==2?3:0));
        var grid=floor==2?plan.third:plan.base;
        var rooms=plan.rooms[floor];
        String number=floor==0?"1":"2";
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) if(grid.get(x,y)==CORRIDOR) {
            var at=cell(atFloor,rot,x,y);
            add("corridor_floor",at,rot);
            if(hall(grid,rooms,x,y-1)) add("carpet_north",at.shift(rot,1,0).up(1),rot);
            if(hall(grid,rooms,x+1,y)) add("carpet_east",at.shift(rot,5,1).up(1),rot);
            if(hall(grid,rooms,x,y+1)) add("carpet_south_"+number,at.shift(rot,-1,5),rot);
            if(hall(grid,rooms,x-1,y)) add("carpet_west_"+number,at.shift(rot,-1,-1),rot);
        }
        String wall="indoors_wall_"+number,open="indoors_door_"+number;
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            boolean start=floor==2&&grid.get(x,y)==START_ROOM;
            if(grid.get(x,y)!=ROOM&&!start) continue;
            int data=rooms.get(x,y),kind=data&TYPE,id=data&ID;
            start=start&&(data&HALL)!=0;
            var candidates=new ArrayList<Integer>();
            if((data&DOOR)!=0)
                for(int d:DIRECTIONS) if(grid.get(x+dx(d),y+dz(d))==CORRIDOR) candidates.add(d);
            int door=candidates.isEmpty()?((data&ORIGIN)!=0?UP:-1):candidates.get(r.nextInt(candidates.size()));
            var at=cell(atFloor,rot,x,y).shift(rot,-1,0);
            if(grid.house(x-1,y)&&!plan.same(x-1,y,floor,id)) add(door==WEST?open:wall,at,rot);
            if(grid.get(x+1,y)==CORRIDOR&&!start) add(door==EAST?open:wall,at.shift(rot,8,0),rot);
            if(grid.house(x,y+1)&&!plan.same(x,y+1,floor,id)) add(door==SOUTH?open:wall,at.shift(rot,7,7),rot+1);
            if(grid.get(x,y-1)==CORRIDOR&&!start) add(door==NORTH?open:wall,at.shift(rot,7,-1),rot+1);
            if(kind==ROOM_1X1) room1x1(at,rot,door,floor);
            else if(kind==ROOM_1X2&&door!=-1) room1x2(at,rot,plan.partner(x,y,floor,id),door,floor,(data&STAIRS)!=0);
            else if(kind==ROOM_2X2&&door!=-1&&door!=UP) {
                int partner=cw(door); if(!plan.same(x+dx(partner),y+dz(partner),floor,id)) partner=opposite(partner);
                room2x2(at,rot,partner,door,floor);
            } else if(kind==ROOM_2X2&&door==UP) add("2x2_s1",at.shift(rot,1,0),rot);
        }
    }

    private static boolean hall(Grid top,Grid rooms,int x,int y) { return top.get(x,y)==CORRIDOR||(rooms.get(x,y)&HALL)!=0; }

    private void roof(Pos origin,int rot,Grid g,Grid above) {
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            if(!g.house(x,y)||(above!=null&&above.house(x,y))) continue;
            var at=cell(origin,rot,x,y);
            add("roof",at.up(3),rot);
            if(!g.house(x+1,y)) add("roof_front",at.shift(rot,6,0),rot);
            if(!g.house(x-1,y)) add("roof_front",at.shift(rot,0,7),rot+2);
            if(!g.house(x,y-1)) add("roof_front",at.shift(rot,-1,0),rot+3);
            if(!g.house(x,y+1)) add("roof_front",at.shift(rot,6,6),rot+1);
        }
        if(above!=null) for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            if(!g.house(x,y)||!above.house(x,y)) continue;
            var at=cell(origin,rot,x,y);
            boolean east=!g.house(x+1,y),west=!g.house(x-1,y),north=!g.house(x,y-1),south=!g.house(x,y+1);
            if(east) add("small_wall",at.shift(rot,7,0),rot);
            if(west) add("small_wall",at.shift(rot,-1,6),rot+2);
            if(north) add("small_wall",at.shift(rot,0,-1),rot+3);
            if(south) add("small_wall",at.shift(rot,6,7),rot+1);
            if(east&&north) add("small_wall_corner",at.shift(rot,7,-2),rot);
            if(east&&south) add("small_wall_corner",at.shift(rot,8,7),rot+1);
            if(west&&north) add("small_wall_corner",at.shift(rot,-2,-1),rot+3);
            if(west&&south) add("small_wall_corner",at.shift(rot,-1,8),rot+2);
        }
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            if(!g.house(x,y)||(above!=null&&above.house(x,y))) continue;
            var at=cell(origin,rot,x,y);
            if(!g.house(x+1,y)) {
                if(!g.house(x,y+1)) add("roof_corner",at.shift(rot,6,6),rot);
                else if(g.house(x+1,y+1)) add("roof_inner_corner",at.shift(rot,6,5),rot);
                if(!g.house(x,y-1)) add("roof_corner",at.shift(rot,6,0),rot+3);
                else if(g.house(x+1,y-1)) add("roof_inner_corner",at.shift(rot,9,-2),rot+1);
            }
            if(!g.house(x-1,y)) {
                if(!g.house(x,y+1)) add("roof_corner",at.shift(rot,0,6),rot+1);
                else if(g.house(x-1,y+1)) add("roof_inner_corner",at.shift(rot,-3,8),rot+3);
                if(!g.house(x,y-1)) add("roof_corner",at,rot+2);
                else if(g.house(x-1,y-1)) add("roof_inner_corner",at.shift(rot,0,1),rot+2);
            }
        }
    }

    private String variant(String type,int count) { return type+(1+r.nextInt(count)); }

    private void room1x1(Pos at,int rot,int door,int floor) {
        String name=variant(floor==0?"1x1_a":"1x1_b",5);
        int piece=0;
        switch(door) {
            case NORTH -> piece=3;
            case WEST -> piece=2;
            case SOUTH -> piece=1;
            case EAST -> { }
            default -> name=variant("1x1_as",4);
        }
        int[] east={1,7,7,1},south={0,0,6,6};
        add(name,at.shift(rot,east[piece],south[piece]),piece+rot);
    }

    private String side(int f,boolean stairs) {
        if(f==0) return variant("1x2_a",9);
        return stairs?"1x2_c_stairs":variant("1x2_c",4);
    }
    private String front(int f,boolean stairs) {
        if(f==0) return variant("1x2_b",5);
        return stairs?"1x2_d_stairs":variant("1x2_d",5);
    }
    private String secret(int f) { return f==0?variant("1x2_s",2):variant("1x2_se",1); }

    private void room1x2(Pos at,int r,int p,int d,int f,boolean stairs) {
        if(d==EAST&&p==SOUTH) add(side(f,stairs),at.shift(r,1,0),r);
        else if(d==EAST&&p==NORTH) add(side(f,stairs),at.shift(r,1,6),r,1);
        else if(d==WEST&&p==NORTH) add(side(f,stairs),at.shift(r,7,6),r+2);
        else if(d==WEST&&p==SOUTH) add(side(f,stairs),at.shift(r,7,0),r,2);
        else if(d==SOUTH&&p==EAST) add(side(f,stairs),at.shift(r,1,0),r+1,1);
        else if(d==SOUTH&&p==WEST) add(side(f,stairs),at.shift(r,7,0),r+1);
        else if(d==NORTH&&p==WEST) add(side(f,stairs),at.shift(r,7,6),r+1,2);
        else if(d==NORTH&&p==EAST) add(side(f,stairs),at.shift(r,1,6),r+3);
        else if(d==SOUTH&&p==NORTH) add(front(f,stairs),at.shift(r,1,-8),r);
        else if(d==NORTH&&p==SOUTH) add(front(f,stairs),at.shift(r,7,14),r+2);
        else if(d==WEST&&p==EAST) add(front(f,stairs),at.shift(r,15,0),r+1);
        else if(d==EAST&&p==WEST) add(front(f,stairs),at.shift(r,-7,6),r+3);
        else if(d==UP&&p==EAST) add(secret(f),at.shift(r,15,0),r+1);
        else if(d==UP&&p==SOUTH) add(secret(f),at.shift(r,1,0),r);
    }

    private void room2x2(Pos at,int r,int p,int d,int f) {
        String name=f==0?variant("2x2_a",4):variant("2x2_b",5);
        if(d==EAST&&p==SOUTH) add(name,at.shift(r,-7,0),r);
        else if(d==EAST&&p==NORTH) add(name,at.shift(r,-7,6),r,1);
        else if(d==NORTH&&p==EAST) add(name,at.shift(r,1,14),r+3);
        else if(d==NORTH&&p==WEST) add(name,at.shift(r,7,14),r+3,1);
        else if(d==SOUTH&&p==WEST) add(name,at.shift(r,7,-8),r+1);
        else if(d==SOUTH&&p==EAST) add(name,at.shift(r,1,-8),r+1,1);
        else if(d==WEST&&p==NORTH) add(name,at.shift(r,15,6),r+2);
        else if(d==WEST&&p==SOUTH) add(name,at.shift(r,15,0),r,2);
        else add(name,at,r);
    }
}
