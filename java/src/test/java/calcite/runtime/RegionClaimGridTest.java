package calcite.runtime;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

public final class RegionClaimGridTest {
    private static final String EXPECTED="c77924c99b5c3bead3c20c683169a9d5f65c0d54352656100f5119f931d976d4";
    private record Area(long id,int dim,long x0,long z0,long x1,long z1){}
    public static void main(String[] args)throws Exception{
        var sha=MessageDigest.getInstance("SHA-256");
        var rng=new Random(1563);
        int checks=0;
        for(int round=0;round<25;round++){
            var layout=new RegionLayout();
            var players=new ArrayList<RegionLayout.Player>();
            var tickets=new ArrayList<RegionLayout.Ticket>();
            for(int i=0;i<100;i++){
                int dim=rng.nextInt(4)-1,x=(i%10)*91-450+rng.nextInt(30),z=(i/10)*91-450+rng.nextInt(30);
                players.add(new RegionLayout.Player(i,dim,x,z,rng.nextInt(14)-1,i));
                if((i&1)==0)tickets.add(new RegionLayout.Ticket(dim,x+7,z-9,rng.nextInt(9)));
            }
            layout.update(players,tickets);
            var old=layout.snapshot();
            checks+=check(old,players,tickets,rng,sha,800);
            var moved=new ArrayList<RegionLayout.Player>();
            for(var p:players)moved.add(new RegionLayout.Player(p.id(),p.id()%13==0?p.dim()+1:p.dim(),
                    p.x()+(p.id()%9==0?2000:1),p.z()-1,p.simulation(),p.slot()));
            layout.update(moved,tickets);
            checks+=check(layout.snapshot(),moved,tickets,rng,sha,400);
            checks+=check(old,players,tickets,rng,sha,400);
        }

        // Bounded-grid construction at both ends of the int domain and a large-radius
        // claim which must remain representable without expanding millions of cells.
        for(boolean huge:List.of(false,true)){
            var layout=new RegionLayout();
            var players=new ArrayList<RegionLayout.Player>();
            for(int i=0;i<12;i++)players.add(new RegionLayout.Player(i,0,
                    i<6?Integer.MIN_VALUE+1000*i:Integer.MAX_VALUE-1000*(i-6),
                    i<6?Integer.MIN_VALUE+1000*i:Integer.MAX_VALUE-1000*(i-6),
                    huge&&i==0?1_000_000:16,i));
            layout.update(players,List.of());
            var snap=layout.snapshot();
            var areas=areas(snap,players);
            for(var p:players){
                for(int dx=-16;dx<=16;dx++)for(int dz=-16;dz<=16;dz++){
                    long lx=(long)p.x()+dx,lz=(long)p.z()+dz;
                    if(lx<Integer.MIN_VALUE||lx>Integer.MAX_VALUE||lz<Integer.MIN_VALUE||lz>Integer.MAX_VALUE)continue;
                    int x=(int)lx,z=(int)lz;
                    long expected=owner(snap,areas,0,x,z);
                    if(snap.owner(0,x,z)!=expected)throw new AssertionError("extreme point");
                    if(!snap.ownsChunkBox(0,expected,x,z,x,z))throw new AssertionError("extreme singleton box");
                    hash(sha,expected);checks++;
                }
            }
            if(snap.ownsChunkBox(0,RegionLayout.GLOBAL,Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MAX_VALUE,Integer.MAX_VALUE))
                throw new AssertionError("full domain box ignores claims");
            if(!snap.ownsChunkBox(0,RegionLayout.GLOBAL,-5,-5,5,5))throw new AssertionError("far unclaimed box");
        }
        var hash=HexFormat.of().formatHex(sha.digest());
        if(!hash.equals(EXPECTED))throw new AssertionError("layout output "+hash);
        System.out.println("region claim grid: "+checks+" brute-force point/box checks, old snapshots, distances and extremes sha256 "+hash);
    }

    private static int check(RegionLayout.Snapshot snap,List<RegionLayout.Player> players,List<RegionLayout.Ticket> tickets,
            Random rng,MessageDigest sha,int n){
        var areas=areas(snap,players);
        for(int i=0;i<n;i++){
            var p=players.get(rng.nextInt(players.size()));
            int dim=(i%17==0)?7:p.dim();
            int x=p.x()+rng.nextInt(151)-75,z=p.z()+rng.nextInt(151)-75;
            int x1=x+rng.nextInt(7),z1=z+rng.nextInt(7);
            long expected=owner(snap,areas,dim,x,z);
            long got=snap.owner(dim,x,z);
            if(got!=expected)throw new AssertionError("owner "+x+" "+z+" "+expected+" != "+got);
            long actor=i%3==0?RegionLayout.GLOBAL:i%5==0?snap.regionOfPlayer(p.id()):expected;
            boolean box=true;
            for(int qx=x;qx<=x1;qx++)for(int qz=z;qz<=z1;qz++)box&=owner(snap,areas,dim,qx,qz)==actor;
            if(snap.ownsChunkBox(dim,actor,x,z,x1,z1)!=box)throw new AssertionError("box "+actor+" "+x+" "+z);
            hash(sha,got);hash(sha,box?1:0);
            var distance=snap.distanceToOtherRegionSquared(dim,actor,x*16.0+.5,z*16.0+.5);
            var outside=snap.distanceToOutsideSquared(dim,actor,x*16.0+.5,z*16.0+.5);
            hash(sha,distance.isEmpty()?Long.MIN_VALUE:Double.doubleToRawLongBits(distance.getAsDouble()));
            hash(sha,outside.isEmpty()?Long.MIN_VALUE:Double.doubleToRawLongBits(outside.getAsDouble()));
        }
        return n;
    }

    private static List<Area> areas(RegionLayout.Snapshot snap,List<RegionLayout.Player> players){
        var all=new ArrayList<Area>();
        for(var region:snap.regions()){
            for(int id:region.players()){
                var p=players.get(id);all.add(area(region.id(),p.dim(),p.x(),p.z(),Math.max(0,p.simulation())));
            }
            for(var ticket:region.tickets())all.add(area(region.id(),ticket.dim(),ticket.x(),ticket.z(),ticket.radius()));
        }
        return all;
    }
    private static Area area(long id,int dim,int x,int z,int r){
        return new Area(id,dim,(long)x-r,(long)z-r,(long)x+r,(long)z+r);
    }
    private static long owner(RegionLayout.Snapshot snap,List<Area> areas,int dim,int x,int z){
        var regions=snap.regionsIn(dim);
        if(regions.isEmpty())return RegionLayout.GLOBAL;
        if(regions.size()==1)return regions.getFirst();
        for(var r:areas)if(r.dim==dim&&x>=r.x0&&x<=r.x1&&z>=r.z0&&z<=r.z1)return r.id;
        return RegionLayout.GLOBAL;
    }
    private static void hash(MessageDigest sha,long value){sha.update(ByteBuffer.allocate(8).putLong(value).array());}
}
