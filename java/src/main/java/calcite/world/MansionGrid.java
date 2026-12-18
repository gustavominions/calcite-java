package calcite.world;

import static calcite.world.StructureGeometry.*;
import java.util.ArrayList;
import java.util.Collections;

/** The seeded three-floor plan and room flags, before any mansion templates are placed. */
final class MansionGrid {
    static final int CLEAR=0,CORRIDOR=1,ROOM=2,START_ROOM=3,BLOCKED=5;
    static final int ROOM_1X1=65536,ROOM_1X2=131072,ROOM_2X2=262144,ORIGIN=1048576,DOOR=2097152,
            STAIRS=4194304,HALL=8388608,TYPE=983040,ID=65535;
    static final int EX=7,EY=4;
    static final int[] DIRECTIONS={NORTH,EAST,SOUTH,WEST};
    static final int SIZE=11;

    static final class Grid {
        final int[] cells=new int[SIZE*SIZE];
        void set(int x,int y,int value) { if(inside(x,y)) cells[x*SIZE+y]=value; }
        int get(int x,int y) { return inside(x,y)?cells[x*SIZE+y]:BLOCKED; }
        void fill(int x0,int y0,int x1,int y1,int value) {
            for(int y=y0;y<=y1;y++) for(int x=x0;x<=x1;x++) set(x,y,value);
        }
        void whenClear(int x,int y,int value) { if(get(x,y)==CLEAR) set(x,y,value); }
        boolean edge(int x,int y,int other) {
            return get(x-1,y)==other||get(x+1,y)==other||get(x,y-1)==other||get(x,y+1)==other;
        }
        boolean house(int x,int y) { int n=get(x,y); return n>=CORRIDOR&&n<BLOCKED; }
        boolean free(int x,int y,Grid floor) { return get(x,y)==ROOM&&floor.get(x,y)==CLEAR; }
        private static boolean inside(int x,int y) { return x>=0&&x<SIZE&&y>=0&&y<SIZE; }
    }

    final Grid base=new Grid(),third=new Grid();
    final Grid[] rooms={new Grid(),new Grid(),new Grid()};

    MansionGrid(WorldgenRandom r) {
        base.fill(EX,EY,EX+1,EY+1,START_ROOM);
        base.fill(EX-1,EY,EX-1,EY+1,ROOM);
        base.fill(EX+2,EY-2,EX+3,EY+3,BLOCKED);
        base.fill(EX+1,EY-2,EX+1,EY-1,CORRIDOR);
        base.fill(EX+1,EY+2,EX+1,EY+3,CORRIDOR);
        base.set(EX-1,EY-1,CORRIDOR); base.set(EX-1,EY+2,CORRIDOR);
        base.fill(0,0,11,1,BLOCKED); base.fill(0,9,11,11,BLOCKED);
        corridor(base,r,EX,EY-2,WEST,6); corridor(base,r,EX,EY+3,WEST,6);
        corridor(base,r,EX-2,EY-1,WEST,3); corridor(base,r,EX-2,EY+2,WEST,3);
        while(clean(base)) { }
        identify(base,rooms[0],r); identify(base,rooms[1],r);
        rooms[0].fill(EX+1,EY,EX+1,EY+1,HALL); rooms[1].fill(EX+1,EY,EX+1,EY+1,HALL);
        prepareThird(r); identify(third,rooms[2],r);
    }

    static int dx(int d) { return d==EAST?1:d==WEST?-1:0; }
    static int dz(int d) { return d==SOUTH?1:d==NORTH?-1:0; }
    static int cw(int d) { return switch(d) { case NORTH->EAST; case EAST->SOUTH; case SOUTH->WEST; default->NORTH; }; }
    static int ccw(int d) { return opposite(cw(d)); }
    static int opposite(int d) { return switch(d) { case NORTH->SOUTH; case SOUTH->NORTH; case EAST->WEST; default->EAST; }; }
    static int rotate(int d,int n) { for(int i=0;i<(n&3);i++) d=cw(d); return d; }
    static int from2d(int n) { return switch(n) { case 0->SOUTH; case 1->WEST; case 2->NORTH; default->EAST; }; }

    boolean same(int x,int y,int floor,int id) { return (rooms[floor].get(x,y)&ID)==id; }
    int partner(int x,int y,int floor,int id) {
        for(int d:DIRECTIONS) if(same(x+dx(d),y+dz(d),floor,id)) return d;
        return -1;
    }

    private static void corridor(Grid g,WorldgenRandom r,int x,int y,int facing,int depth) {
        if(depth<=0) return;
        int fx=dx(facing),fz=dz(facing);
        g.set(x,y,CORRIDOR); g.whenClear(x+fx,y+fz,CORRIDOR);
        for(int i=0;i<8;i++) {
            int next=from2d(r.nextInt(4));
            if(next==opposite(facing)||(next==EAST&&r.nextBoolean())) continue;
            int a=dx(next),b=dz(next);
            if(g.get(x+fx+a,y+fz+b)==CLEAR&&g.get(x+fx+2*a,y+fz+2*b)==CLEAR) {
                corridor(g,r,x+fx+a,y+fz+b,next,depth-1); break;
            }
        }
        int cw=cw(facing),ccw=ccw(facing);
        g.whenClear(x+dx(cw),y+dz(cw),ROOM); g.whenClear(x+dx(ccw),y+dz(ccw),ROOM);
        g.whenClear(x+fx+dx(cw),y+fz+dz(cw),ROOM); g.whenClear(x+fx+dx(ccw),y+fz+dz(ccw),ROOM);
        g.whenClear(x+2*fx,y+2*fz,ROOM); g.whenClear(x+2*dx(cw),y+2*dz(cw),ROOM);
        g.whenClear(x+2*dx(ccw),y+2*dz(ccw),ROOM);
    }

    private static int count(Grid g,int x,int y,boolean diagonals) {
        int n=0;
        if(diagonals) {
            if(g.house(x+1,y+1)) n++; if(g.house(x-1,y+1)) n++;
            if(g.house(x+1,y-1)) n++; if(g.house(x-1,y-1)) n++;
        } else for(int d:DIRECTIONS) if(g.house(x+dx(d),y+dz(d))) n++;
        return n;
    }

    private static boolean clean(Grid g) {
        boolean changed=false;
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            if(g.get(x,y)!=CLEAR) continue;
            int n=count(g,x,y,false);
            if(n>=3||(n==2&&count(g,x,y,true)<=1)) { g.set(x,y,ROOM); changed=true; }
        }
        return changed;
    }

    private void prepareThird(WorldgenRandom r) {
        var openings=new ArrayList<Integer>();
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            int data=rooms[1].get(x,y);
            if((data&TYPE)==ROOM_1X2&&(data&DOOR)!=0) openings.add((x<<8)|y);
        }
        if(openings.isEmpty()) { third.fill(0,0,SIZE,SIZE,BLOCKED); return; }
        int spot=openings.get(r.nextInt(openings.size())),x0=spot>>8,y0=spot&255;
        int data=rooms[1].get(x0,y0);
        rooms[1].set(x0,y0,data|STAIRS);
        int dir=partner(x0,y0,1,data&ID),ex=x0+dx(dir),ey=y0+dz(dir);
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) {
            if(!base.house(x,y)) third.set(x,y,BLOCKED);
            else if(x==x0&&y==y0) third.set(x,y,START_ROOM);
            else if(x==ex&&y==ey) { third.set(x,y,START_ROOM); rooms[2].set(x,y,HALL); }
        }
        var dirs=new ArrayList<Integer>();
        for(int d:DIRECTIONS) if(third.get(ex+dx(d),ey+dz(d))==CLEAR) dirs.add(d);
        if(dirs.isEmpty()) { third.fill(0,0,SIZE,SIZE,BLOCKED); rooms[1].set(x0,y0,data); return; }
        int heading=dirs.get(r.nextInt(dirs.size()));
        corridor(third,r,ex+dx(heading),ey+dz(heading),heading,4);
        while(clean(third)) { }
    }

    private static void identify(Grid from,Grid rooms,WorldgenRandom random) {
        var candidates=new ArrayList<Integer>();
        for(int y=0;y<SIZE;y++) for(int x=0;x<SIZE;x++) if(from.get(x,y)==ROOM) candidates.add((x<<8)|y);
        for(int i=candidates.size();i>1;i--) Collections.swap(candidates,i-1,random.nextInt(i));
        int id=10;
        for(int cell:candidates) {
            int x=cell>>8,y=cell&255;
            if(rooms.get(x,y)!=CLEAR) continue;
            int ax=x,bx=x,ay=y,by=y,kind=ROOM_1X1;
            if(from.free(x+1,y,rooms)&&from.free(x,y+1,rooms)&&from.free(x+1,y+1,rooms)) { bx++; by++; kind=ROOM_2X2; }
            else if(from.free(x-1,y,rooms)&&from.free(x,y+1,rooms)&&from.free(x-1,y+1,rooms)) { ax--; by++; kind=ROOM_2X2; }
            else if(from.free(x-1,y,rooms)&&from.free(x,y-1,rooms)&&from.free(x-1,y-1,rooms)) { ax--; ay--; kind=ROOM_2X2; }
            else if(from.free(x+1,y,rooms)) { bx++; kind=ROOM_1X2; }
            else if(from.free(x,y+1,rooms)) { by++; kind=ROOM_1X2; }
            else if(from.free(x-1,y,rooms)) { ax--; kind=ROOM_1X2; }
            else if(from.free(x,y-1,rooms)) { ay--; kind=ROOM_1X2; }
            int sx=random.nextBoolean()?ax:bx,sy=random.nextBoolean()?ay:by,door=DOOR;
            if(!from.edge(sx,sy,CORRIDOR)) {
                sx=sx==ax?bx:ax; sy=sy==ay?by:ay;
                if(!from.edge(sx,sy,CORRIDOR)) {
                    sy=sy==ay?by:ay;
                    if(!from.edge(sx,sy,CORRIDOR)) {
                        sx=sx==ax?bx:ax; sy=sy==ay?by:ay;
                        if(!from.edge(sx,sy,CORRIDOR)) { sx=ax; sy=ay; door=0; }
                    }
                }
            }
            for(int yy=ay;yy<=by;yy++) for(int xx=ax;xx<=bx;xx++)
                rooms.set(xx,yy,kind|id|(xx==sx&&yy==sy?ORIGIN|door:0));
            id++;
        }
    }
}
