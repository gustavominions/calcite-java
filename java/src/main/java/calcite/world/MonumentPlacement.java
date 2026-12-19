package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Ocean monument graph and chunk-clipped building geometry. */
final class MonumentPlacement {
    private static final int DOWN=0,UP=1,NORTH=2,SOUTH=3,WEST=4,EAST=5;
    private static final int ENTRY=0,CORE=1,DOUBLE_XY=2,DOUBLE_YZ=3,DOUBLE_Z=4,DOUBLE_X=5,DOUBLE_Y=6,
            SIMPLE_TOP=7,SIMPLE=8,WING=9,PENTHOUSE=10;
    private static final int GRAY=state("prismarine"),LIGHT=state("prismarine_bricks"),BLACK=state("dark_prismarine"),
            LAMP=state("sea_lantern"),WATER=state("water"),AIR=state("air"),GOLD=state("gold_block"),SPONGE=state("wet_sponge"),
            ICE=state("ice"),PACKED=state("packed_ice"),BLUE=state("blue_ice");
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static int index(int x,int y,int z){return y*25+z*5+x;}
    private static int back(int d){return d^1;}
    private static final class Graph {
        final int[] grid=new int[75],index=new int[49],scan=new int[49];
        final int[][] links=new int[49][6];
        final boolean[][] open=new boolean[49][6];
        final boolean[] claimed=new boolean[49],source=new boolean[49];
        int size;
        Graph(){Arrays.fill(grid,-1);for(var row:links)Arrays.fill(row,-1);}
        int add(int i){index[size]=i;return size++;}
        void connect(int a,int d,int b){links[a][d]=b;links[b][back(d)]=a;}
        int link(int a,int d){return links[a][d];}
        boolean open(int a,int d){return open[a][d];}
        boolean free(int a,int d){return open(a,d)&&link(a,d)>=0&&!claimed[link(a,d)];}
        int openings(int a){int n=0;for(boolean b:open[a])if(b)n++;return n;}
        void openingsFromLinks(int a){for(int d=0;d<6;d++)open[a][d]=link(a,d)>=0;}
        boolean reaches(int a,int mark){
            if(source[a])return true;scan[a]=mark;
            for(int d=0;d<6;d++){int b=link(a,d);if(b>=0&&open[a][d]&&scan[b]!=mark&&reaches(b,mark))return true;}
            return false;
        }
    }
    private record Room(int kind,int home,StructureStarts.Box box,int design) {}
    private record Building(Graph graph,List<Room> rooms) {}
    private static StructureStarts.Box move(StructureStarts.Box b,int x,int y,int z){
        return new StructureStarts.Box(b.minX()+x,b.minY()+y,b.minZ()+z,b.maxX()+x,b.maxY()+y,b.maxZ()+z);
    }
    private static StructureStarts.Box corners(int x0,int y0,int z0,int x1,int y1,int z1){
        return new StructureStarts.Box(Math.min(x0,x1),Math.min(y0,y1),Math.min(z0,z1),Math.max(x0,x1),Math.max(y0,y1),Math.max(z0,z1));
    }
    private static StructureStarts.Box roomBox(int index,int dir,int w,int h,int depth){
        int x=index%5,z=index/5%5,y=index/25;
        var b=new StructureStarts.Box(0,0,0,(dir==0||dir==2?w:depth)*8-1,h*4-1,(dir==0||dir==2?depth:w)*8-1);
        return switch(dir){case 2->move(b,x*8,y*4,-(z+depth)*8+1);case 0->move(b,x*8,y*4,z*8);
            case 1->move(b,-(z+depth)*8+1,y*4,x*8);case 3->move(b,z*8,y*4,x*8);default->throw new IllegalArgumentException();};
    }
    private static Room fitted(Graph g,int kind,int home,int dir,int w,int h,int d,int design){
        return new Room(kind,home,roomBox(g.index[home],dir,w,h,d),design);
    }
    private record Frame(StructureStarts.Box box,int dir) {
        int x(int x,int z){return switch(dir){case 0,2->box.minX()+x;case 1->box.maxX()-z;case 3->box.minX()+z;default->x;};}
        int y(int y){return box.minY()+y;}
        int z(int x,int z){return switch(dir){case 0->box.minZ()+z;case 2->box.maxZ()-z;case 1,3->box.minZ()+x;default->z;};}
        StructureStarts.Box corners(int x0,int y0,int z0,int x1,int y1,int z1){
            return MonumentPlacement.corners(x(x0,z0),y(y0),z(x0,z0),x(x1,z1),y(y1),z(x1,z1));
        }
    }
    private static Building build(long seed,StructureStarts.Piece piece){
        var b=piece.box();int dir=piece.direction();var random=WorldgenRandom.legacy(0);
        random.setLargeFeatureSeed(seed,(b.minX()+29)>>4,(b.minZ()+29)>>4);random.nextInt(4);
        var g=new Graph();
        for(int y=0;y<2;y++)for(int x=0;x<5;x++)for(int z=0;z<4;z++){
            int n=index(x,y,z);g.grid[n]=g.add(n);
        }
        for(int x=1;x<4;x++)for(int z=0;z<2;z++){int n=index(x,2,z);g.grid[n]=g.add(n);}
        int[] sx={0,0,0,0,-1,1},sy={-1,1,0,0,0,0},sz={0,0,-1,1,0,0};
        for(int x=0;x<5;x++)for(int z=0;z<5;z++)for(int y=0;y<3;y++){
            int here=g.grid[index(x,y,z)];if(here<0)continue;
            for(int d=0;d<6;d++){
                int nx=x+sx[d],ny=y+sy[d],nz=z+sz[d];
                if(nx<0||nx>=5||nz<0||nz>=5||ny<0||ny>=3)continue;
                int there=g.grid[index(nx,ny,nz)];if(there>=0)g.connect(here,nz==z?d:back(d),there);
            }
        }
        int source=g.grid[index(2,0,0)],roof=g.add(1003),left=g.add(1001),right=g.add(1002);
        g.connect(g.grid[index(2,2,0)],UP,roof);g.connect(g.grid[index(0,1,0)],SOUTH,left);g.connect(g.grid[index(4,1,0)],SOUTH,right);
        g.claimed[roof]=g.claimed[left]=g.claimed[right]=true;g.source[source]=true;
        int core=g.grid[index(random.nextInt(4),0,2)],ce=g.link(core,EAST),cn=g.link(core,NORTH),cen=g.link(ce,NORTH),cu=g.link(core,UP);
        for(int n:new int[]{core,ce,cn,cen,cu,g.link(ce,UP),g.link(cn,UP),g.link(cen,UP)})g.claimed[n]=true;
        var defs=new ArrayList<Integer>();for(int n:g.grid)if(n>=0){g.openingsFromLinks(n);defs.add(n);}
        g.openingsFromLinks(roof);
        for(int i=defs.size();i>1;i--){int j=random.nextInt(i);var old=defs.set(i-1,defs.get(j));defs.set(j,old);}
        int scan=1;
        for(int home:defs){int closed=0;
            for(int attempt=0;closed<2&&attempt<5;attempt++){
                int d=random.nextInt(6);if(!g.open(home,d))continue;int other=g.link(home,d);
                g.open[home][d]=false;g.open[other][back(d)]=false;
                boolean found=g.reaches(home,scan++);if(found)found=g.reaches(other,scan++);
                if(found)closed++;else{g.open[home][d]=true;g.open[other][back(d)]=true;}
            }
        }
        defs.add(roof);defs.add(left);defs.add(right);g.claimed[source]=true;
        var rooms=new ArrayList<Room>();rooms.add(fitted(g,ENTRY,source,dir,1,1,1,0));rooms.add(fitted(g,CORE,core,dir,2,2,2,0));
        for(int home:defs){if(g.claimed[home]||g.index[home]>=75)continue;
            int e=g.link(home,EAST),n=g.link(home,NORTH),u=g.link(home,UP);
            boolean oe=g.free(home,EAST),on=g.free(home,NORTH),ou=g.free(home,UP);
            Room room;
            if(oe&&ou&&g.open(e,UP)&&!g.claimed[g.link(e,UP)]){
                for(int v:new int[]{home,e,u,g.link(e,UP)})g.claimed[v]=true;room=fitted(g,DOUBLE_XY,home,dir,2,2,1,0);
            }else if(on&&ou&&g.open(n,UP)&&!g.claimed[g.link(n,UP)]){
                for(int v:new int[]{home,n,u,g.link(n,UP)})g.claimed[v]=true;room=fitted(g,DOUBLE_YZ,home,dir,1,2,2,0);
            }else if(on){g.claimed[home]=g.claimed[n]=true;room=fitted(g,DOUBLE_Z,home,dir,1,1,2,0);}
            else if(oe){g.claimed[home]=g.claimed[e]=true;room=fitted(g,DOUBLE_X,home,dir,2,1,1,0);}
            else if(ou){g.claimed[home]=g.claimed[u]=true;room=fitted(g,DOUBLE_Y,home,dir,1,2,1,0);}
            else if(!g.open(home,WEST)&&!g.open(home,EAST)&&!g.open(home,NORTH)&&!g.open(home,SOUTH)&&!g.open(home,UP)){
                g.claimed[home]=true;room=fitted(g,SIMPLE_TOP,home,dir,1,1,1,0);
            }else{g.claimed[home]=true;room=fitted(g,SIMPLE,home,dir,1,1,1,random.nextInt(3));}
            rooms.add(room);
        }
        var f=new Frame(b,dir);int ox=f.x(9,22),oy=f.y(0),oz=f.z(9,22);
        rooms.replaceAll(r->new Room(r.kind(),r.home(),move(r.box(),ox,oy,oz),r.design()));
        int wings=random.nextInt()&1;
        rooms.add(new Room(WING,-1,f.corners(1,1,1,23,8,21),wings));
        rooms.add(new Room(WING,-1,f.corners(34,1,1,56,8,21),1-wings));
        rooms.add(new Room(PENTHOUSE,-1,f.corners(22,13,22,35,17,35),0));
        return new Building(g,List.copyOf(rooms));
    }
    private final FeatureRegion region;
    private final int cx,cz;
    private final StructurePainter painter;
    MonumentPlacement(FeatureRegion region,int cx,int cz){this.region=region;this.cx=cx;this.cz=cz;painter=new StructurePainter(region,cx,cz);}
    private record Pen(StructureStarts.Box box,int dir,Frame frame) {}
    private Pen pen(StructureStarts.Box box,int dir){return new Pen(box,dir,new Frame(box,dir));}
    private void frame(Pen p){painter.frame(new StructureStarts.Piece("minecraft:omb",p.box(),p.dir(),0,java.util.Map.of()));}
    private boolean crosses(Pen p,int x0,int z0,int x1,int z1){
        var a=p.frame().corners(x0,0,z0,x1,0,z1);int x=cx<<4,z=cz<<4;
        return a.maxX()>=x&&a.minX()<=x+15&&a.maxZ()>=z&&a.minZ()<=z+15;
    }
    private void put(Pen p,int state,int... coords){frame(p);painter.blocks(state,coords);}
    private void bx(Pen p,int state,int... coords){frame(p);painter.boxes(state,coords);}
    private void waters(Pen p,int... coords){
        frame(p);
        for(int i=0;i<coords.length;i+=6)for(int y=coords[i+1];y<=coords[i+4];y++)
            for(int x=coords[i];x<=coords[i+3];x++)for(int z=coords[i+2];z<=coords[i+5];z++){
                int here=painter.get(x,y,z);String name=FeatureFacts.block(here);
                if(here==ICE||here==PACKED||here==BLUE||name.equals("minecraft:water"))continue;
                painter.put(p.frame().y(y)>=region.seaLevel()?AIR:WATER,x,y,z);
            }
    }
    private void fillOnly(Pen p,int x0,int y0,int z0,int x1,int y1,int z1,int state){
        frame(p);for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)
            if(painter.get(x,y,z)==WATER)painter.put(state,x,y,z);
    }
    private void floorOf(Graph g,int home,Pen p,int xo,int zo,int of){
        if(g.index[home]/25==0)return;
        if(g.open(of,DOWN)){
            bx(p,GRAY,xo,0,zo,xo+2,0,zo+7,xo+5,0,zo,xo+7,0,zo+7,xo+3,0,zo,xo+4,0,zo+2,xo+3,0,zo+5,xo+4,0,zo+7);
            bx(p,LIGHT,xo+3,0,zo+2,xo+4,0,zo+2,xo+3,0,zo+5,xo+4,0,zo+5,xo+2,0,zo+3,xo+2,0,zo+4,xo+5,0,zo+3,xo+5,0,zo+4);
        }else bx(p,GRAY,xo,0,zo,xo+7,0,zo+7);
    }
    private void elder(Pen p,int x,int y,int z,WorldgenRandom random){
        var f=p.frame();int wx=f.x(x,z),wy=f.y(y),wz=f.z(x,z);
        if(wx>>4==cx&&wz>>4==cz&&wy>=region.level().minY()+1&&wy<region.level().topExclusive())
            StockStructureMobs.spawn(region,new FeatureRegion.Pos(wx,wy,wz),"minecraft:elder_guardian",true);
    }

    void place(StructureStarts.Piece piece,WorldgenRandom random) {
        var building=build(region.seed(),piece);
        var g=building.graph();
        var p=pen(piece.box(),piece.direction());
        int height=Math.max(region.seaLevel(),64)-piece.box().minY();
        waters(p,0,0,0,58,height,58);
        wing(g,0,0,p,random);
        wing(g,33,1,p,random);
        entranceArchs(g,0,0,p,random);
        entranceWall(g,0,0,p,random);
        roofPiece(g,0,0,p,random);
        lowerWall(g,0,0,p,random);
        middleWall(g,0,0,p,random);
        upperWall(g,0,0,p,random);
        for(int px=0;px<7;px++)for(int pz=0;pz<7;) {
            if(pz==0&&px==3)pz=6;
            int x0=px*9,z0=pz*9;
            frame(p);
            for(int w=0;w<4;w++)for(int dz=0;dz<4;dz++){
                painter.put(LIGHT,x0+w,0,z0+dz);
                painter.fillDown(LIGHT,x0+w,-1,z0+dz);
            }
            pz+=px!=0&&px!=6?6:1;
        }
        for(int i=0;i<5;i++)waters(p,-1-i,i*2,-1-i,-1-i,23,58+i,
                58+i,i*2,-1-i,58+i,23,58+i,-i,i*2,-1-i,57+i,23,-1-i,
                -i,i*2,58+i,57+i,23,58+i);
        for(var room:building.rooms()){
            var b=room.box();
            if(b.maxX()<(cx<<4)||b.minX()>(cx<<4)+15||b.maxZ()<(cz<<4)||b.minZ()>(cz<<4)+15
                    ||b.maxY()<region.level().minY()+1||b.minY()>=region.level().topExclusive())continue;
            var q=pen(b,piece.direction());int home=room.home(),design=room.design();
            switch(room.kind()){
                case ENTRY -> entryRoom(g,home,design,q,random);
                case CORE -> coreRoom(g,home,design,q,random);
                case DOUBLE_XY -> doubleXyRoom(g,home,design,q,random);
                case DOUBLE_YZ -> doubleYzRoom(g,home,design,q,random);
                case DOUBLE_Z -> doubleZRoom(g,home,design,q,random);
                case DOUBLE_X -> doubleXRoom(g,home,design,q,random);
                case DOUBLE_Y -> doubleYRoom(g,home,design,q,random);
                case SIMPLE_TOP -> simpleTopRoom(g,home,design,q,random);
                case SIMPLE -> simpleRoom(g,home,design,q,random);
                case WING -> wingRoom(g,home,design,q,random);
                case PENTHOUSE -> penthouse(g,home,design,q,random);
                default -> throw new IllegalStateException("unknown monument room");
            }
        }
    }

    // Chunk-clipped monument building and room geometry.

    private void wing(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        boolean flipped=design!=0; int xo=home;
        if (!crosses(p, xo, 0, xo + 23, 20)) {
        return;
        }
        bx(p, GRAY, xo, 0, 0, xo + 24, 0, 20);
        waters(p, xo, 1, 0, xo + 24, 10, 20);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, xo + i, i + 1, i, xo + i, i + 1, 20, xo + i + 7, i + 5, i + 7, xo + i + 7, i + 5, 20, xo + 17 - i, i + 5, i + 7, xo + 17 - i, i + 5, 20, xo + 24 - i, i + 1, i, xo + 24 - i, i + 1, 20, xo + i + 1, i + 1, i, xo + 23 - i, i + 1, i, xo + i + 8, i + 5, i + 7, xo + 16 - i, i + 5, i + 7);
        }
        bx(p, GRAY, xo + 4, 4, 4, xo + 6, 4, 20, xo + 7, 4, 4, xo + 17, 4, 6, xo + 18, 4, 4, xo + 20, 4, 20, xo + 11, 8, 11, xo + 13, 8, 20);
        put(p, LIGHT, xo + 12, 9, 12, xo + 12, 9, 15, xo + 12, 9, 18);
        int left = xo + ((flipped) ? 19 : 5);
        int right = xo + ((flipped) ? 5 : 19);
        int z = 20;
        while (z >= 5) {
        put(p, LIGHT, left, 5, z);
        z -= 3;
        }
        z = 19;
        while (z >= 7) {
        put(p, LIGHT, right, 5, z);
        z -= 3;
        }
        for (int i=0; i<4; i++) {
        int x = (flipped) ? xo + 24 - (17 - i * 3) : xo + 17 - i * 3;
        put(p, LIGHT, x, 5, 5);
        }
        put(p, LIGHT, right, 5, 5);
        bx(p, GRAY, xo + 11, 1, 12, xo + 13, 7, 12, xo + 12, 1, 11, xo + 12, 7, 13);
    }

    private void entranceArchs(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        if (!crosses(p, 22, 5, 35, 17)) {
        return;
        }
        waters(p, 25, 0, 0, 32, 8, 20);
        for (int i=0; i<4; i++) {
        int z = 5 + i * 4;
        bx(p, LIGHT, 24, 2, z, 24, 4, z, 22, 4, z, 23, 4, z);
        put(p, LIGHT, 25, 5, z, 26, 6, z);
        put(p, LAMP, 26, 5, z);
        bx(p, LIGHT, 33, 2, z, 33, 4, z, 34, 4, z, 35, 4, z);
        put(p, LIGHT, 32, 5, z, 31, 6, z);
        put(p, LAMP, 31, 5, z);
        bx(p, GRAY, 27, 6, z, 30, 6, z);
        }
    }

    private void entranceWall(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        if (!crosses(p, 15, 20, 42, 21)) {
        return;
        }
        bx(p, GRAY, 15, 0, 21, 42, 0, 21);
        waters(p, 26, 1, 21, 31, 3, 21);
        bx(p, GRAY, 21, 12, 21, 36, 12, 21, 17, 11, 21, 40, 11, 21, 16, 10, 21, 41, 10, 21, 15, 7, 21, 42, 9, 21, 16, 6, 21, 41, 6, 21, 17, 5, 21, 40, 5, 21, 21, 4, 21, 36, 4, 21, 22, 3, 21, 26, 3, 21, 31, 3, 21, 35, 3, 21, 23, 2, 21, 25, 2, 21, 32, 2, 21, 34, 2, 21);
        bx(p, LIGHT, 28, 4, 20, 29, 4, 21);
        put(p, LIGHT, 27, 3, 21, 30, 3, 21, 26, 2, 21, 31, 2, 21, 25, 1, 21, 32, 1, 21);
        for (int i=0; i<7; i++) {
        put(p, BLACK, 28 - i, 6 + i, 21, 29 + i, 6 + i, 21);
        }
        for (int i=0; i<4; i++) {
        put(p, BLACK, 28 - i, 9 + i, 21, 29 + i, 9 + i, 21);
        }
        put(p, BLACK, 28, 12, 21, 29, 12, 21);
        for (int i=0; i<3; i++) {
        put(p, BLACK, 22 - i * 2, 8, 21, 22 - i * 2, 9, 21, 35 + i * 2, 8, 21, 35 + i * 2, 9, 21);
        }
        waters(p, 15, 13, 21, 42, 15, 21, 15, 1, 21, 15, 6, 21, 16, 1, 21, 16, 5, 21, 17, 1, 21, 20, 4, 21, 21, 1, 21, 21, 3, 21, 22, 1, 21, 22, 2, 21, 23, 1, 21, 24, 1, 21, 42, 1, 21, 42, 6, 21, 41, 1, 21, 41, 5, 21, 37, 1, 21, 40, 4, 21, 36, 1, 21, 36, 3, 21, 33, 1, 21, 34, 1, 21, 35, 1, 21, 35, 2, 21);
    }

    private void roofPiece(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        if (!crosses(p, 21, 21, 36, 36)) {
        return;
        }
        bx(p, GRAY, 21, 0, 22, 36, 0, 36);
        waters(p, 21, 1, 22, 36, 23, 36);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, 21 + i, 13 + i, 21 + i, 36 - i, 13 + i, 21 + i, 21 + i, 13 + i, 36 - i, 36 - i, 13 + i, 36 - i, 21 + i, 13 + i, 22 + i, 21 + i, 13 + i, 35 - i, 36 - i, 13 + i, 22 + i, 36 - i, 13 + i, 35 - i);
        }
        bx(p, GRAY, 25, 16, 25, 32, 16, 32);
        bx(p, LIGHT, 25, 17, 25, 25, 19, 25, 32, 17, 25, 32, 19, 25, 25, 17, 32, 25, 19, 32, 32, 17, 32, 32, 19, 32);
        put(p, LIGHT, 26, 20, 26, 27, 21, 27);
        put(p, LAMP, 27, 20, 27);
        put(p, LIGHT, 26, 20, 31, 27, 21, 30);
        put(p, LAMP, 27, 20, 30);
        put(p, LIGHT, 31, 20, 31, 30, 21, 30);
        put(p, LAMP, 30, 20, 30);
        put(p, LIGHT, 31, 20, 26, 30, 21, 27);
        put(p, LAMP, 30, 20, 27);
        bx(p, GRAY, 28, 21, 27, 29, 21, 27, 27, 21, 28, 27, 21, 29, 28, 21, 30, 29, 21, 30, 30, 21, 28, 30, 21, 29);
    }

    private void lowerWall(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        if (crosses(p, 0, 21, 6, 58)) {
        bx(p, GRAY, 0, 0, 21, 6, 0, 57);
        waters(p, 0, 1, 21, 6, 7, 57);
        bx(p, GRAY, 4, 4, 21, 6, 4, 53);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, i, i + 1, 21, i, i + 1, 57 - i);
        }
        int z = 23;
        while (z < 53) {
        put(p, LIGHT, 5, 5, z);
        z += 3;
        }
        put(p, LIGHT, 5, 5, 52);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, i, i + 1, 21, i, i + 1, 57 - i);
        }
        bx(p, GRAY, 4, 1, 52, 6, 3, 52, 5, 1, 51, 5, 3, 53);
        }
        if (crosses(p, 51, 21, 58, 58)) {
        bx(p, GRAY, 51, 0, 21, 57, 0, 57);
        waters(p, 51, 1, 21, 57, 7, 57);
        bx(p, GRAY, 51, 4, 21, 53, 4, 53);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, 57 - i, i + 1, 21, 57 - i, i + 1, 57 - i);
        }
        int z = 23;
        while (z < 53) {
        put(p, LIGHT, 52, 5, z);
        z += 3;
        }
        put(p, LIGHT, 52, 5, 52);
        bx(p, GRAY, 51, 1, 52, 53, 3, 52, 52, 1, 51, 52, 3, 53);
        }
        if (crosses(p, 0, 51, 57, 57)) {
        bx(p, GRAY, 7, 0, 51, 50, 0, 57);
        waters(p, 7, 1, 51, 50, 10, 57);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, i + 1, i + 1, 57 - i, 56 - i, i + 1, 57 - i);
        }
        }
    }

    private void middleWall(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        if (crosses(p, 7, 21, 13, 50)) {
        bx(p, GRAY, 7, 0, 21, 13, 0, 50);
        waters(p, 7, 1, 21, 13, 10, 50);
        bx(p, GRAY, 11, 8, 21, 13, 8, 53);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, i + 7, i + 5, 21, i + 7, i + 5, 54);
        }
        int z = 21;
        while (z <= 45) {
        put(p, LIGHT, 12, 9, z);
        z += 3;
        }
        }
        if (crosses(p, 44, 21, 50, 54)) {
        bx(p, GRAY, 44, 0, 21, 50, 0, 50);
        waters(p, 44, 1, 21, 50, 10, 50);
        bx(p, GRAY, 44, 8, 21, 46, 8, 53);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, 50 - i, i + 5, 21, 50 - i, i + 5, 54);
        }
        int z = 21;
        while (z <= 45) {
        put(p, LIGHT, 45, 9, z);
        z += 3;
        }
        }
        if (crosses(p, 8, 44, 49, 54)) {
        bx(p, GRAY, 14, 0, 44, 43, 0, 50);
        waters(p, 14, 1, 44, 43, 10, 50);
        int x = 12;
        while (x <= 45) {
        put(p, LIGHT, x, 9, 45, x, 9, 52);
        if (x == 12 || x == 18 || x == 24 || x == 33 || x == 39 || x == 45) {
        put(p, LIGHT, x, 9, 47, x, 9, 50, x, 10, 45, x, 10, 46, x, 10, 51, x, 10, 52, x, 11, 47, x, 11, 50, x, 12, 48, x, 12, 49);
        }
        x += 3;
        }
        for (int i=0; i<3; i++) {
        bx(p, GRAY, 8 + i, 5 + i, 54, 49 - i, 5 + i, 54);
        }
        bx(p, LIGHT, 11, 8, 54, 46, 8, 54);
        bx(p, GRAY, 14, 8, 44, 43, 8, 53);
        }
    }

    private void upperWall(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        if (crosses(p, 14, 21, 20, 43)) {
        bx(p, GRAY, 14, 0, 21, 20, 0, 43);
        waters(p, 14, 1, 22, 20, 14, 43);
        bx(p, GRAY, 18, 12, 22, 20, 12, 39);
        bx(p, LIGHT, 18, 12, 21, 20, 12, 21);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, i + 14, i + 9, 21, i + 14, i + 9, 43 - i);
        }
        int z = 23;
        while (z <= 39) {
        put(p, LIGHT, 19, 13, z);
        z += 3;
        }
        }
        if (crosses(p, 37, 21, 43, 43)) {
        bx(p, GRAY, 37, 0, 21, 43, 0, 43);
        waters(p, 37, 1, 22, 43, 14, 43);
        bx(p, GRAY, 37, 12, 22, 39, 12, 39);
        bx(p, LIGHT, 37, 12, 21, 39, 12, 21);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, 43 - i, i + 9, 21, 43 - i, i + 9, 43 - i);
        }
        int z = 23;
        while (z <= 39) {
        put(p, LIGHT, 38, 13, z);
        z += 3;
        }
        }
        if (crosses(p, 15, 37, 42, 43)) {
        bx(p, GRAY, 21, 0, 37, 36, 0, 43);
        waters(p, 21, 1, 37, 36, 14, 43);
        bx(p, GRAY, 21, 12, 37, 36, 12, 39);
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, 15 + i, i + 9, 43 - i, 42 - i, i + 9, 43 - i);
        }
        int x = 21;
        while (x <= 36) {
        put(p, LIGHT, x, 13, 38);
        x += 3;
        }
        }
    }

    private void coreRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        fillOnly(p, 1, 8, 0, 14, 8, 14, GRAY);
        bx(p, LIGHT, 0, 7, 0, 0, 7, 15, 15, 7, 0, 15, 7, 15, 1, 7, 0, 15, 7, 0, 1, 7, 15, 14, 7, 15);
        for (int y=1; y<7; y++) {
        int s = (y == 2 || y == 6) ? GRAY : LIGHT;
        int[] xs = {0, 15};
        for (int x : xs) {
        bx(p, s, x, y, 0, x, y, 1, x, y, 6, x, y, 9, x, y, 14, x, y, 15);
        }
        bx(p, s, 1, y, 0, 1, y, 0, 6, y, 0, 9, y, 0, 14, y, 0, 14, y, 0, 1, y, 15, 14, y, 15);
        }
        bx(p, BLACK, 6, 3, 6, 9, 6, 9);
        bx(p, GOLD, 7, 4, 7, 8, 5, 8);
        int[] ys = {3, 6};
        for (int y : ys) {
        put(p, LAMP, 6, y, 6, 6, y, 9, 9, y, 6, 9, y, 9);
        }
        bx(p, LIGHT, 5, 1, 6, 5, 2, 6, 5, 1, 9, 5, 2, 9, 10, 1, 6, 10, 2, 6, 10, 1, 9, 10, 2, 9, 6, 1, 5, 6, 2, 5, 9, 1, 5, 9, 2, 5, 6, 1, 10, 6, 2, 10, 9, 1, 10, 9, 2, 10, 5, 2, 5, 5, 6, 5, 5, 2, 10, 5, 6, 10, 10, 2, 5, 10, 6, 5, 10, 2, 10, 10, 6, 10, 5, 7, 1, 5, 7, 6, 10, 7, 1, 10, 7, 6, 5, 7, 9, 5, 7, 14, 10, 7, 9, 10, 7, 14, 1, 7, 5, 6, 7, 5, 1, 7, 10, 6, 7, 10, 9, 7, 5, 14, 7, 5, 9, 7, 10, 14, 7, 10, 2, 1, 2, 2, 1, 3, 3, 1, 2, 3, 1, 2, 13, 1, 2, 13, 1, 3, 12, 1, 2, 12, 1, 2, 2, 1, 12, 2, 1, 13, 3, 1, 13, 3, 1, 13, 13, 1, 12, 13, 1, 13, 12, 1, 13, 12, 1, 13);
    }

    private void doubleXRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        int east = g.link(home, EAST);
        int west = home;
        floorOf(g, home, p, 8, 0, east);
        floorOf(g, home, p, 0, 0, west);
        if (g.link(west, UP) < 0) {
        fillOnly(p, 1, 4, 1, 7, 4, 6, GRAY);
        }
        if (g.link(east, UP) < 0) {
        fillOnly(p, 8, 4, 1, 14, 4, 6, GRAY);
        }
        bx(p, LIGHT, 0, 3, 0, 0, 3, 7, 15, 3, 0, 15, 3, 7, 1, 3, 0, 15, 3, 0, 1, 3, 7, 14, 3, 7);
        bx(p, GRAY, 0, 2, 0, 0, 2, 7, 15, 2, 0, 15, 2, 7, 1, 2, 0, 15, 2, 0, 1, 2, 7, 14, 2, 7);
        bx(p, LIGHT, 0, 1, 0, 0, 1, 7, 15, 1, 0, 15, 1, 7, 1, 1, 0, 15, 1, 0, 1, 1, 7, 14, 1, 7, 5, 1, 0, 10, 1, 4);
        bx(p, GRAY, 6, 2, 0, 9, 2, 3);
        bx(p, LIGHT, 5, 3, 0, 10, 3, 4);
        put(p, LAMP, 6, 2, 3, 9, 2, 3);
        if (g.open(west, SOUTH)) {
        waters(p, 3, 1, 0, 4, 2, 0);
        }
        if (g.open(west, NORTH)) {
        waters(p, 3, 1, 7, 4, 2, 7);
        }
        if (g.open(west, WEST)) {
        waters(p, 0, 1, 3, 0, 2, 4);
        }
        if (g.open(east, SOUTH)) {
        waters(p, 11, 1, 0, 12, 2, 0);
        }
        if (g.open(east, NORTH)) {
        waters(p, 11, 1, 7, 12, 2, 7);
        }
        if (g.open(east, EAST)) {
        waters(p, 15, 1, 3, 15, 2, 4);
        }
    }

    private void doubleXyRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        int east = g.link(home, EAST);
        int west = home;
        int west_up = g.link(west, UP);
        int east_up = g.link(east, UP);
        floorOf(g, home, p, 8, 0, east);
        floorOf(g, home, p, 0, 0, west);
        if (g.link(west_up, UP) < 0) {
        fillOnly(p, 1, 8, 1, 7, 8, 6, GRAY);
        }
        if (g.link(east_up, UP) < 0) {
        fillOnly(p, 8, 8, 1, 14, 8, 6, GRAY);
        }
        for (int y=1; y<8; y++) {
        int s = (y == 2 || y == 6) ? GRAY : LIGHT;
        bx(p, s, 0, y, 0, 0, y, 7, 15, y, 0, 15, y, 7, 1, y, 0, 15, y, 0, 1, y, 7, 14, y, 7);
        }
        bx(p, LIGHT, 2, 1, 3, 2, 7, 4, 3, 1, 2, 4, 7, 2, 3, 1, 5, 4, 7, 5, 13, 1, 3, 13, 7, 4, 11, 1, 2, 12, 7, 2, 11, 1, 5, 12, 7, 5, 5, 1, 3, 5, 3, 4, 10, 1, 3, 10, 3, 4, 5, 7, 2, 10, 7, 5, 5, 5, 2, 5, 7, 2, 10, 5, 2, 10, 7, 2, 5, 5, 5, 5, 7, 5, 10, 5, 5, 10, 7, 5);
        put(p, LIGHT, 6, 6, 2, 9, 6, 2, 6, 6, 5, 9, 6, 5);
        bx(p, LIGHT, 5, 4, 3, 6, 4, 4, 9, 4, 3, 10, 4, 4);
        put(p, LAMP, 5, 4, 2, 5, 4, 5, 10, 4, 2, 10, 4, 5);
        if (g.open(west, SOUTH)) {
        waters(p, 3, 1, 0, 4, 2, 0);
        }
        if (g.open(west, NORTH)) {
        waters(p, 3, 1, 7, 4, 2, 7);
        }
        if (g.open(west, WEST)) {
        waters(p, 0, 1, 3, 0, 2, 4);
        }
        if (g.open(east, SOUTH)) {
        waters(p, 11, 1, 0, 12, 2, 0);
        }
        if (g.open(east, NORTH)) {
        waters(p, 11, 1, 7, 12, 2, 7);
        }
        if (g.open(east, EAST)) {
        waters(p, 15, 1, 3, 15, 2, 4);
        }
        if (g.open(west_up, SOUTH)) {
        waters(p, 3, 5, 0, 4, 6, 0);
        }
        if (g.open(west_up, NORTH)) {
        waters(p, 3, 5, 7, 4, 6, 7);
        }
        if (g.open(west_up, WEST)) {
        waters(p, 0, 5, 3, 0, 6, 4);
        }
        if (g.open(east_up, SOUTH)) {
        waters(p, 11, 5, 0, 12, 6, 0);
        }
        if (g.open(east_up, NORTH)) {
        waters(p, 11, 5, 7, 12, 6, 7);
        }
        if (g.open(east_up, EAST)) {
        waters(p, 15, 5, 3, 15, 6, 4);
        }
    }

    private void doubleYRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        floorOf(g, home, p, 0, 0, home);
        int above = g.link(home, UP);
        if (g.link(above, UP) < 0) {
        fillOnly(p, 1, 8, 1, 6, 8, 6, GRAY);
        }
        bx(p, LIGHT, 0, 4, 0, 0, 4, 7, 7, 4, 0, 7, 4, 7, 1, 4, 0, 6, 4, 0, 1, 4, 7, 6, 4, 7, 2, 4, 1, 2, 4, 2, 1, 4, 2, 1, 4, 2, 5, 4, 1, 5, 4, 2, 6, 4, 2, 6, 4, 2, 2, 4, 5, 2, 4, 6, 1, 4, 5, 1, 4, 5, 5, 4, 5, 5, 4, 6, 6, 4, 5, 6, 4, 5);
        int level = home;
        int y = 1;
        while (y <= 5) {
        if (g.open(level, SOUTH)) {
        bx(p, LIGHT, 2, y, 0, 2, y + 2, 0, 5, y, 0, 5, y + 2, 0, 3, y + 2, 0, 4, y + 2, 0);
        } else {
        bx(p, LIGHT, 0, y, 0, 7, y + 2, 0);
        bx(p, GRAY, 0, y + 1, 0, 7, y + 1, 0);
        }
        if (g.open(level, NORTH)) {
        bx(p, LIGHT, 2, y, 7, 2, y + 2, 7, 5, y, 7, 5, y + 2, 7, 3, y + 2, 7, 4, y + 2, 7);
        } else {
        bx(p, LIGHT, 0, y, 7, 7, y + 2, 7);
        bx(p, GRAY, 0, y + 1, 7, 7, y + 1, 7);
        }
        if (g.open(level, WEST)) {
        bx(p, LIGHT, 0, y, 2, 0, y + 2, 2, 0, y, 5, 0, y + 2, 5, 0, y + 2, 3, 0, y + 2, 4);
        } else {
        bx(p, LIGHT, 0, y, 0, 0, y + 2, 7);
        bx(p, GRAY, 0, y + 1, 0, 0, y + 1, 7);
        }
        if (g.open(level, EAST)) {
        bx(p, LIGHT, 7, y, 2, 7, y + 2, 2, 7, y, 5, 7, y + 2, 5, 7, y + 2, 3, 7, y + 2, 4);
        } else {
        bx(p, LIGHT, 7, y, 0, 7, y + 2, 7);
        bx(p, GRAY, 7, y + 1, 0, 7, y + 1, 7);
        }
        level = above;
        y += 4;
        }
    }

    private void doubleYzRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        int north = g.link(home, NORTH);
        int south = home;
        int north_up = g.link(north, UP);
        int south_up = g.link(south, UP);
        floorOf(g, home, p, 0, 8, north);
        floorOf(g, home, p, 0, 0, south);
        if (g.link(south_up, UP) < 0) {
        fillOnly(p, 1, 8, 1, 6, 8, 7, GRAY);
        }
        if (g.link(north_up, UP) < 0) {
        fillOnly(p, 1, 8, 8, 6, 8, 14, GRAY);
        }
        for (int y=1; y<8; y++) {
        int s = (y == 2 || y == 6) ? GRAY : LIGHT;
        bx(p, s, 0, y, 0, 0, y, 15, 7, y, 0, 7, y, 15, 1, y, 0, 6, y, 0, 1, y, 15, 6, y, 15);
        }
        for (int y=1; y<8; y++) {
        int s = (y == 2 || y == 6) ? LAMP : BLACK;
        bx(p, s, 3, y, 7, 4, y, 8);
        }
        if (g.open(south, SOUTH)) {
        waters(p, 3, 1, 0, 4, 2, 0);
        }
        if (g.open(south, EAST)) {
        waters(p, 7, 1, 3, 7, 2, 4);
        }
        if (g.open(south, WEST)) {
        waters(p, 0, 1, 3, 0, 2, 4);
        }
        if (g.open(north, NORTH)) {
        waters(p, 3, 1, 15, 4, 2, 15);
        }
        if (g.open(north, WEST)) {
        waters(p, 0, 1, 11, 0, 2, 12);
        }
        if (g.open(north, EAST)) {
        waters(p, 7, 1, 11, 7, 2, 12);
        }
        if (g.open(south_up, SOUTH)) {
        waters(p, 3, 5, 0, 4, 6, 0);
        }
        if (g.open(south_up, EAST)) {
        waters(p, 7, 5, 3, 7, 6, 4);
        bx(p, LIGHT, 5, 4, 2, 6, 4, 5, 6, 1, 2, 6, 3, 2, 6, 1, 5, 6, 3, 5);
        }
        if (g.open(south_up, WEST)) {
        waters(p, 0, 5, 3, 0, 6, 4);
        bx(p, LIGHT, 1, 4, 2, 2, 4, 5, 1, 1, 2, 1, 3, 2, 1, 1, 5, 1, 3, 5);
        }
        if (g.open(north_up, NORTH)) {
        waters(p, 3, 5, 15, 4, 6, 15);
        }
        if (g.open(north_up, WEST)) {
        waters(p, 0, 5, 11, 0, 6, 12);
        bx(p, LIGHT, 1, 4, 10, 2, 4, 13, 1, 1, 10, 1, 3, 10, 1, 1, 13, 1, 3, 13);
        }
        if (g.open(north_up, EAST)) {
        waters(p, 7, 5, 11, 7, 6, 12);
        bx(p, LIGHT, 5, 4, 10, 6, 4, 13, 6, 1, 10, 6, 3, 10, 6, 1, 13, 6, 3, 13);
        }
    }

    private void doubleZRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        int north = g.link(home, NORTH);
        int south = home;
        floorOf(g, home, p, 0, 8, north);
        floorOf(g, home, p, 0, 0, south);
        if (g.link(south, UP) < 0) {
        fillOnly(p, 1, 4, 1, 6, 4, 7, GRAY);
        }
        if (g.link(north, UP) < 0) {
        fillOnly(p, 1, 4, 8, 6, 4, 14, GRAY);
        }
        bx(p, LIGHT, 0, 3, 0, 0, 3, 15, 7, 3, 0, 7, 3, 15, 1, 3, 0, 7, 3, 0, 1, 3, 15, 6, 3, 15);
        bx(p, GRAY, 0, 2, 0, 0, 2, 15, 7, 2, 0, 7, 2, 15, 1, 2, 0, 7, 2, 0, 1, 2, 15, 6, 2, 15);
        bx(p, LIGHT, 0, 1, 0, 0, 1, 15, 7, 1, 0, 7, 1, 15, 1, 1, 0, 7, 1, 0, 1, 1, 15, 6, 1, 15, 1, 1, 1, 1, 1, 2, 6, 1, 1, 6, 1, 2, 1, 3, 1, 1, 3, 2, 6, 3, 1, 6, 3, 2, 1, 1, 13, 1, 1, 14, 6, 1, 13, 6, 1, 14, 1, 3, 13, 1, 3, 14, 6, 3, 13, 6, 3, 14, 2, 1, 6, 2, 3, 6, 5, 1, 6, 5, 3, 6, 2, 1, 9, 2, 3, 9, 5, 1, 9, 5, 3, 9, 3, 2, 6, 4, 2, 6, 3, 2, 9, 4, 2, 9, 2, 2, 7, 2, 2, 8, 5, 2, 7, 5, 2, 8);
        put(p, LAMP, 2, 2, 5, 5, 2, 5, 2, 2, 10, 5, 2, 10);
        put(p, LIGHT, 2, 3, 5, 5, 3, 5, 2, 3, 10, 5, 3, 10);
        if (g.open(south, SOUTH)) {
        waters(p, 3, 1, 0, 4, 2, 0);
        }
        if (g.open(south, EAST)) {
        waters(p, 7, 1, 3, 7, 2, 4);
        }
        if (g.open(south, WEST)) {
        waters(p, 0, 1, 3, 0, 2, 4);
        }
        if (g.open(north, NORTH)) {
        waters(p, 3, 1, 15, 4, 2, 15);
        }
        if (g.open(north, WEST)) {
        waters(p, 0, 1, 11, 0, 2, 12);
        }
        if (g.open(north, EAST)) {
        waters(p, 7, 1, 11, 7, 2, 12);
        }
    }

    private void entryRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        bx(p, LIGHT, 0, 3, 0, 2, 3, 7, 5, 3, 0, 7, 3, 7, 0, 2, 0, 1, 2, 7, 6, 2, 0, 7, 2, 7, 0, 1, 0, 0, 1, 7, 7, 1, 0, 7, 1, 7, 0, 1, 7, 7, 3, 7, 1, 1, 0, 2, 3, 0, 5, 1, 0, 6, 3, 0);
        if (g.open(home, NORTH)) {
        waters(p, 3, 1, 7, 4, 2, 7);
        }
        if (g.open(home, WEST)) {
        waters(p, 0, 1, 3, 1, 2, 4);
        }
        if (g.open(home, EAST)) {
        waters(p, 6, 1, 3, 7, 2, 4);
        }
    }

    private void penthouse(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        bx(p, LIGHT, 2, -1, 2, 11, -1, 11);
        bx(p, GRAY, 0, -1, 0, 1, -1, 11, 12, -1, 0, 13, -1, 11, 2, -1, 0, 11, -1, 1, 2, -1, 12, 11, -1, 13);
        bx(p, LIGHT, 0, 0, 0, 0, 0, 13, 13, 0, 0, 13, 0, 13, 1, 0, 0, 12, 0, 0, 1, 0, 13, 12, 0, 13);
        int i = 2;
        while (i <= 11) {
        put(p, LAMP, 0, 0, i, 13, 0, i, i, 0, 0);
        i += 3;
        }
        bx(p, LIGHT, 2, 0, 3, 4, 0, 9, 9, 0, 3, 11, 0, 9, 4, 0, 9, 9, 0, 11);
        put(p, LIGHT, 5, 0, 8, 8, 0, 8, 10, 0, 10, 3, 0, 10);
        bx(p, BLACK, 3, 0, 3, 3, 0, 7, 10, 0, 3, 10, 0, 7, 6, 0, 10, 7, 0, 10);
        int[] xs = {3, 10};
        for (int x : xs) {
        int z = 2;
        while (z <= 8) {
        bx(p, LIGHT, x, 0, z, x, 2, z);
        z += 3;
        }
        }
        bx(p, LIGHT, 5, 0, 10, 5, 2, 10, 8, 0, 10, 8, 2, 10);
        bx(p, BLACK, 6, -1, 7, 7, -1, 8);
        waters(p, 6, -1, 3, 7, -1, 4);
        elder(p, 6, 1, 6, random);
    }

    private void simpleRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        floorOf(g, home, p, 0, 0, home);
        if (g.link(home, UP) < 0) {
        fillOnly(p, 1, 4, 1, 6, 4, 6, GRAY);
        }
        boolean pillar = design != 0 && random.nextBoolean() && !g.open(home, DOWN) && !g.open(home, UP) && g.openings(home) > 1;
        if (design == 0) {
        bx(p, LIGHT, 0, 1, 0, 2, 1, 2, 0, 3, 0, 2, 3, 2);
        bx(p, GRAY, 0, 2, 0, 0, 2, 2, 1, 2, 0, 2, 2, 0);
        put(p, LAMP, 1, 2, 1);
        bx(p, LIGHT, 5, 1, 0, 7, 1, 2, 5, 3, 0, 7, 3, 2);
        bx(p, GRAY, 7, 2, 0, 7, 2, 2, 5, 2, 0, 6, 2, 0);
        put(p, LAMP, 6, 2, 1);
        bx(p, LIGHT, 0, 1, 5, 2, 1, 7, 0, 3, 5, 2, 3, 7);
        bx(p, GRAY, 0, 2, 5, 0, 2, 7, 1, 2, 7, 2, 2, 7);
        put(p, LAMP, 1, 2, 6);
        bx(p, LIGHT, 5, 1, 5, 7, 1, 7, 5, 3, 5, 7, 3, 7);
        bx(p, GRAY, 7, 2, 5, 7, 2, 7, 5, 2, 7, 6, 2, 7);
        put(p, LAMP, 6, 2, 6);
        if (g.open(home, SOUTH)) {
        bx(p, LIGHT, 3, 3, 0, 4, 3, 0);
        } else {
        bx(p, LIGHT, 3, 3, 0, 4, 3, 1);
        bx(p, GRAY, 3, 2, 0, 4, 2, 0);
        bx(p, LIGHT, 3, 1, 0, 4, 1, 1);
        }
        if (g.open(home, NORTH)) {
        bx(p, LIGHT, 3, 3, 7, 4, 3, 7);
        } else {
        bx(p, LIGHT, 3, 3, 6, 4, 3, 7);
        bx(p, GRAY, 3, 2, 7, 4, 2, 7);
        bx(p, LIGHT, 3, 1, 6, 4, 1, 7);
        }
        if (g.open(home, WEST)) {
        bx(p, LIGHT, 0, 3, 3, 0, 3, 4);
        } else {
        bx(p, LIGHT, 0, 3, 3, 1, 3, 4);
        bx(p, GRAY, 0, 2, 3, 0, 2, 4);
        bx(p, LIGHT, 0, 1, 3, 1, 1, 4);
        }
        if (g.open(home, EAST)) {
        bx(p, LIGHT, 7, 3, 3, 7, 3, 4);
        } else {
        bx(p, LIGHT, 6, 3, 3, 7, 3, 4);
        bx(p, GRAY, 7, 2, 3, 7, 2, 4);
        bx(p, LIGHT, 6, 1, 3, 7, 1, 4);
        }
        } else if (design == 1) {
        bx(p, LIGHT, 2, 1, 2, 2, 3, 2, 2, 1, 5, 2, 3, 5, 5, 1, 5, 5, 3, 5, 5, 1, 2, 5, 3, 2);
        put(p, LAMP, 2, 2, 2, 2, 2, 5, 5, 2, 5, 5, 2, 2);
        bx(p, LIGHT, 0, 1, 0, 1, 3, 0, 0, 1, 1, 0, 3, 1, 0, 1, 7, 1, 3, 7, 0, 1, 6, 0, 3, 6, 6, 1, 7, 7, 3, 7, 7, 1, 6, 7, 3, 6, 6, 1, 0, 7, 3, 0, 7, 1, 1, 7, 3, 1);
        put(p, GRAY, 1, 2, 0, 0, 2, 1, 1, 2, 7, 0, 2, 6, 6, 2, 7, 7, 2, 6, 6, 2, 0, 7, 2, 1);
        if (!g.open(home, SOUTH)) {
        bx(p, LIGHT, 1, 3, 0, 6, 3, 0);
        bx(p, GRAY, 1, 2, 0, 6, 2, 0);
        bx(p, LIGHT, 1, 1, 0, 6, 1, 0);
        }
        if (!g.open(home, NORTH)) {
        bx(p, LIGHT, 1, 3, 7, 6, 3, 7);
        bx(p, GRAY, 1, 2, 7, 6, 2, 7);
        bx(p, LIGHT, 1, 1, 7, 6, 1, 7);
        }
        if (!g.open(home, WEST)) {
        bx(p, LIGHT, 0, 3, 1, 0, 3, 6);
        bx(p, GRAY, 0, 2, 1, 0, 2, 6);
        bx(p, LIGHT, 0, 1, 1, 0, 1, 6);
        }
        if (!g.open(home, EAST)) {
        bx(p, LIGHT, 7, 3, 1, 7, 3, 6);
        bx(p, GRAY, 7, 2, 1, 7, 2, 6);
        bx(p, LIGHT, 7, 1, 1, 7, 1, 6);
        }
        } else if (design == 2) {
        plainWalls(g,home,design,p,random);
        if (g.open(home, SOUTH)) {
        waters(p, 3, 1, 0, 4, 2, 0);
        }
        if (g.open(home, NORTH)) {
        waters(p, 3, 1, 7, 4, 2, 7);
        }
        if (g.open(home, WEST)) {
        waters(p, 0, 1, 3, 0, 2, 4);
        }
        if (g.open(home, EAST)) {
        waters(p, 7, 1, 3, 7, 2, 4);
        }
        }
        if (pillar) {
        bx(p, LIGHT, 3, 1, 3, 4, 1, 4);
        bx(p, GRAY, 3, 2, 3, 4, 2, 4);
        bx(p, LIGHT, 3, 3, 3, 4, 3, 4);
        }
    }

    private void plainWalls(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        bx(p, LIGHT, 0, 1, 0, 0, 1, 7, 7, 1, 0, 7, 1, 7, 1, 1, 0, 6, 1, 0, 1, 1, 7, 6, 1, 7);
        bx(p, BLACK, 0, 2, 0, 0, 2, 7, 7, 2, 0, 7, 2, 7, 1, 2, 0, 6, 2, 0, 1, 2, 7, 6, 2, 7);
        bx(p, LIGHT, 0, 3, 0, 0, 3, 7, 7, 3, 0, 7, 3, 7, 1, 3, 0, 6, 3, 0, 1, 3, 7, 6, 3, 7);
        bx(p, BLACK, 0, 1, 3, 0, 2, 4, 7, 1, 3, 7, 2, 4, 3, 1, 0, 4, 2, 0, 3, 1, 7, 4, 2, 7);
    }

    private void simpleTopRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        floorOf(g, home, p, 0, 0, home);
        if (g.link(home, UP) < 0) {
        fillOnly(p, 1, 4, 1, 6, 4, 6, GRAY);
        }
        for (int x=1; x<7; x++) {
        for (int z=1; z<7; z++) {
        if (random.nextInt(3) != 0) {
        int y0 = 2 + ((random.nextInt(4) == 0) ? 0 : 1);
        bx(p, SPONGE, x, y0, z, x, 3, z);
        }
        }
        }
        plainWalls(g,home,design,p,random);
        if (g.open(home, SOUTH)) {
        waters(p, 3, 1, 0, 4, 2, 0);
        }
    }

    private void wingRoom(Graph g,int home,int design,Pen p,WorldgenRandom random) {
        if (design == 0) {
        for (int i=0; i<4; i++) {
        bx(p, LIGHT, 10 - i, 3 - i, 20 - i, 12 + i, 3 - i, 20);
        }
        bx(p, LIGHT, 7, 0, 6, 15, 0, 16, 6, 0, 6, 6, 3, 20, 16, 0, 6, 16, 3, 20, 7, 1, 7, 7, 1, 20, 15, 1, 7, 15, 1, 20, 7, 1, 6, 9, 3, 6, 13, 1, 6, 15, 3, 6, 8, 1, 7, 9, 1, 7, 13, 1, 7, 14, 1, 7, 9, 0, 5, 13, 0, 5);
        bx(p, BLACK, 10, 0, 7, 12, 0, 7, 8, 0, 10, 8, 0, 12, 14, 0, 10, 14, 0, 12);
        int z = 18;
        while (z >= 7) {
        put(p, LAMP, 6, 3, z, 16, 3, z);
        z -= 3;
        }
        put(p, LAMP, 10, 0, 10, 12, 0, 10, 10, 0, 12, 12, 0, 12, 8, 3, 6, 14, 3, 6);
        int[] xs = {4, 18};
        for (int zc : xs) {
        for (int xc : xs) {
        put(p, LIGHT, xc, 2, zc);
        put(p, LAMP, xc, 1, zc);
        put(p, LIGHT, xc, 0, zc);
        }
        }
        put(p, LIGHT, 9, 7, 20, 13, 7, 20);
        bx(p, LIGHT, 6, 0, 21, 7, 4, 21, 15, 0, 21, 16, 4, 21);
        elder(p, 11, 2, 16, random);
        } else if (design == 1) {
        bx(p, LIGHT, 9, 3, 18, 13, 3, 20, 9, 0, 18, 9, 2, 18, 13, 0, 18, 13, 2, 18);
        int[] ends = {9, 13};
        for (int x : ends) {
        put(p, LIGHT, x, 6, 20);
        put(p, LAMP, x, 5, 20);
        put(p, LIGHT, x, 4, 20);
        }
        bx(p, LIGHT, 7, 3, 7, 15, 3, 14);
        int[] posts = {10, 12};
        for (int x : posts) {
        bx(p, LIGHT, x, 0, 10, x, 6, 10, x, 0, 12, x, 6, 12);
        put(p, LAMP, x, 0, 10, x, 0, 12, x, 4, 10, x, 4, 12);
        }
        int[] sides = {8, 14};
        for (int x : sides) {
        bx(p, LIGHT, x, 0, 7, x, 2, 7, x, 0, 14, x, 2, 14);
        }
        bx(p, BLACK, 8, 3, 8, 8, 3, 13, 14, 3, 8, 14, 3, 13);
        elder(p, 11, 5, 13, random);
        }
    }
}

