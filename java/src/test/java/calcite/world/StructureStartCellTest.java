package calcite.world;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import calcite.world.StructureStarts.Box;
import calcite.world.StructureStarts.Piece;
import calcite.world.StructureStarts.Start;

public final class StructureStartCellTest {
    private record Match(ChunkPos pos,Start start,int adaptation) {}
    public static void main(String[] args) {
        var rnd=new Random(1270);
        var entries=new HashMap<ChunkPos,List<Start>>();
        var index=new StructureStartIndex(s->s.equals("plain")?0:1);
        var positions=new ArrayList<ChunkPos>();
        for(int x=-21;x<=21;x++)for(int z=-21;z<=21;z++)if(rnd.nextInt(4)==0)positions.add(new ChunkPos(x,z));
        Collections.shuffle(positions,rnd);
        for(var pos:positions) {
            var rows=new ArrayList<Start>();
            for(String id:List.of("plain","buried")) {
                var pieces=new ArrayList<Piece>();
                for(int j=rnd.nextInt(4);j>0;j--) {
                    int x=pos.x()*16+rnd.nextInt(97)-48,z=pos.z()*16+rnd.nextInt(97)-48;
                    pieces.add(piece(new Box(x,0,z,x+15+rnd.nextInt(64),55,z+15+rnd.nextInt(64))));
                }
                rows.add(new Start(id,pos.x(),pos.z(),List.copyOf(pieces)));
            }
            entries.put(pos,List.copyOf(rows));index.put(pos,rows);
        }
        int checks=0;
        for(int round=0;round<4;round++) {
            for(int cx=-23;cx<=23;cx++)for(int cz=-23;cz<=23;cz++) {
                var actual=index.intersecting(cx,cz).stream().map(h->new Match(h.key(),h.start(),h.adaptation())).toList();
                if(!actual.equals(scan(entries,cx,cz)))throw new AssertionError("different start order or bounds at "+cx+","+cz);
                checks++;
            }
            for(int n=0;n<80;n++) {
                var pos=positions.get(rnd.nextInt(positions.size()));
                var next=n%2==0?List.<Start>of():List.of(new Start("buried",pos.x(),pos.z(),
                        List.of(piece(new Box(16*pos.x()-12,10,16*pos.z()-12,16*pos.x()+12,15,16*pos.z()+12)))));
                entries.put(pos,next);index.put(pos,next);
            }
        }
        System.out.printf("%d ordered radius-eight reference queries over insertion, replacement and removal%n",checks);
    }

    private static Piece piece(Box b) { return new Piece("one",b,0,0,Map.of()); }
    private static List<Match> scan(Map<ChunkPos,List<Start>> entries,int cx,int cz) {
        var hits=new ArrayList<Match>();
        for(int sx=cx-8;sx<=cx+8;sx++)for(int sz=cz-8;sz<=cz+8;sz++) {
            var pos=new ChunkPos(sx,sz);
            for(var start:entries.getOrDefault(pos,List.of())) {
                if(start.pieces().isEmpty())continue;
                int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
                for(var piece:start.pieces()) {
                    var b=piece.box();minX=Math.min(b.minX(),minX);maxX=Math.max(b.maxX(),maxX);
                    minZ=Math.min(b.minZ(),minZ);maxZ=Math.max(b.maxZ(),maxZ);
                }
                int pad=start.id().equals("plain")?0:12,x=cx*16,z=cz*16;
                if(maxX+pad>=x&&minX-pad<=x+15&&maxZ+pad>=z&&minZ-pad<=z+15)
                    hits.add(new Match(pos,start,pad==0?0:1));
            }
        }
        return hits;
    }
}
