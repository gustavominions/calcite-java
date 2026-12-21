package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.StructureStarts.Piece;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** The recursive End city section generators and their cross-section collision checks. */
final class EndCityStarts {
    private enum Section { HOUSE,TOWER,BRIDGE,FAT }
    private static final int[][] TOWER_BRIDGES={{0,1,-1,0},{1,6,-1,1},{3,0,-1,5},{2,5,-1,6}};
    private static final int[][] FAT_BRIDGES={{0,4,-1,0},{1,12,-1,4},{3,0,-1,8},{2,8,-1,12}};
    private static final int MIN_HEIGHT=60;
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};

    private record Positioned(String name,int x,int y,int z,int rotation,boolean overwrites,Piece piece) {}
    private static final class Placed {
        final Positioned geometry;
        int section;
        Placed(Positioned geometry) { this.geometry=geometry; }
        Piece saved() {
            var p=geometry.piece;
            var map=new LinkedHashMap<>(p.extra());
            map.put("Template",new StringTag(geometry.name));
            return new Piece(p.id(),p.box(),p.direction(),section,map);
        }
    }

    private final StructureStarts world;
    private final WorldgenRandom random;
    private boolean ship;

    private EndCityStarts(StructureStarts world,WorldgenRandom random) { this.world=world; this.random=random; }

    static List<Piece> generate(int x,int z,WorldgenRandom random,StructureStarts world,Set<String> allowed) {
        x+=7; z+=7;
        if(!world.potential(x,z,allowed)) return List.of();
        int rotation=random.nextInt(4),ox=(rotation==1||rotation==2)?-5:5,oz=(rotation==2||rotation==3)?-5:5;
        int y=world.lowestForEndCity(x,z,ox,oz,MIN_HEIGHT);
        if(y<MIN_HEIGHT||!world.valid(x,y,z,allowed)) return List.of();
        var city=new EndCityStarts(world,random);
        var accepted=new ArrayList<Placed>();
        var b=city.make("base_floor",x,y,z,rotation,true); accepted.add(b);
        var s=city.add(accepted,b,-1,0,-1,"second_floor_1",rotation,false);
        var t=city.add(accepted,s,-1,4,-1,"third_floor_1",rotation,false);
        var r=city.add(accepted,t,-1,8,-1,"third_roof",rotation,true);
        city.children(Section.TOWER,1,r,0,0,0,accepted);
        return accepted.stream().map(Placed::saved).toList();
    }

    private Placed make(String name,int x,int y,int z,int rotation,boolean overwrite) {
        var settings=new LinkedHashMap<String,Tag>();
        settings.put("Rot",new StringTag(TURNS[rotation])); settings.put("OW",new ByteTag((byte)(overwrite?1:0)));
        var piece=world.template("minecraft:ecp","minecraft:end_city/"+name,x,y,z,rotation,0,0,settings);
        return new Placed(new Positioned(name,x,y,z,rotation,overwrite,piece));
    }

    private Placed add(List<Placed> result,Placed parent,int dx,int dy,int dz,String name,int rot,boolean overwrite) {
        var from=parent.geometry;
        int[] xz=StructureStarts.transform(dx,dz,from.rotation,0,0);
        var p=make(name,from.x+xz[0],from.y+dy,from.z+xz[1],rot,overwrite);
        result.add(p); return p;
    }

    private boolean children(Section section,int depth,Placed parent,int dx,int dy,int dz,List<Placed> filled) {
        if(depth>8) return false;
        var child=new ArrayList<Placed>();
        boolean made=switch(section) {
            case HOUSE -> house(depth,parent,dx,dy,dz,child);
            case TOWER -> tower(depth,parent,child);
            case BRIDGE -> bridge(depth,parent,child);
            case FAT -> fat(depth,parent,child);
        };
        if(!made) return false;
        int mark=random.nextInt();
        for(var piece:child) {
            piece.section=mark;
            for(var other:filled) {
                if(!StructureGeometry.intersects(other.geometry.piece.box(),piece.geometry.piece.box())) continue;
                if(other.section!=parent.section) return false;
                break;
            }
        }
        filled.addAll(child);
        return true;
    }

    private boolean house(int depth,Placed parent,int dx,int dy,int dz,List<Placed> list) {
        if(depth>8) return false;
        int r=parent.geometry.rotation;
        var last=add(list,parent,dx,dy,dz,"base_floor",r,true);
        int floors=random.nextInt(3);
        if(floors==0) add(list,last,-1,4,-1,"base_roof",r,true);
        else {
            last=add(list,last,-1,0,-1,"second_floor_2",r,false);
            if(floors==1) last=add(list,last,-1,8,-1,"second_roof",r,false);
            else {
                last=add(list,last,-1,4,-1,"third_floor_2",r,false);
                last=add(list,last,-1,8,-1,"third_roof",r,true);
            }
            children(Section.TOWER,depth+1,last,0,0,0,list);
        }
        return true;
    }

    private boolean tower(int depth,Placed parent,List<Placed> list) {
        int r=parent.geometry.rotation;
        var last=add(list,parent,3+random.nextInt(2),-3,3+random.nextInt(2),"tower_base",r,true);
        last=add(list,last,0,7,0,"tower_piece",r,true);
        var bridge=random.nextInt(3)==0?last:null;
        int n=1+random.nextInt(3);
        for(int i=0;i<n;i++) {
            last=add(list,last,0,4,0,"tower_piece",r,true);
            if(i<n-1&&random.nextBoolean()) bridge=last;
        }
        if(bridge!=null) addBridges(depth,bridge,list,TOWER_BRIDGES);
        else if(depth!=7) return children(Section.FAT,depth+1,last,0,0,0,list);
        add(list,last,-1,4,-1,"tower_top",r,true);
        return true;
    }

    private boolean bridge(int depth,Placed parent,List<Placed> list) {
        int r=parent.geometry.rotation,n=1+random.nextInt(4);
        var last=add(list,parent,0,0,-4,"bridge_piece",r,true);
        last.section=-1;
        int dy=0;
        for(int i=0;i<n;i++) {
            if(random.nextBoolean()) {
                last=add(list,last,0,dy,-4,"bridge_piece",r,true);
                dy=0;
            } else {
                last=random.nextBoolean()?add(list,last,0,dy,-4,"bridge_steep_stairs",r,true)
                        :add(list,last,0,dy,-8,"bridge_gentle_stairs",r,true);
                dy=4;
            }
        }
        if(!ship&&random.nextInt(10-depth)==0) {
            add(list,last,-8+random.nextInt(8),dy,-70+random.nextInt(10),"ship",r,true);
            ship=true;
        } else if(!children(Section.HOUSE,depth+1,last,-3,dy+1,-11,list)) return false;
        last=add(list,last,4,dy,0,"bridge_end",(r+2)&3,true);
        last.section=-1;
        return true;
    }

    private boolean fat(int depth,Placed parent,List<Placed> list) {
        int r=parent.geometry.rotation;
        var last=add(list,parent,-3,4,-3,"fat_tower_base",r,true);
        last=add(list,last,0,4,0,"fat_tower_middle",r,true);
        for(int i=0;i<2&&random.nextInt(3)!=0;i++) {
            last=add(list,last,0,8,0,"fat_tower_middle",r,true);
            addBridges(depth,last,list,FAT_BRIDGES);
        }
        add(list,last,-2,8,-2,"fat_tower_top",r,true);
        return true;
    }

    private void addBridges(int depth,Placed parent,List<Placed> sections,int[][] shapes) {
        int r=parent.geometry.rotation;
        for(var form:shapes) if(random.nextBoolean()) {
            var start=add(sections,parent,form[1],form[2],form[3],"bridge_end",(r+form[0])&3,true);
            children(Section.BRIDGE,depth+1,start,0,0,0,sections);
        }
    }
}
