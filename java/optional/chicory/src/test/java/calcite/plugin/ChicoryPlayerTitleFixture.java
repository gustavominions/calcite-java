package calcite.plugin;

import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class ChicoryPlayerTitleFixture {
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static final UUID ID=new UUID(23,1);
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(int n,int region){
        var id=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,n,1).raw(),"p"+n,n==1?ID:new UUID(23,n));
        return new CalciteV1PlayerView.Player(id,WORLD,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,region,0,0,"",false);
    }
    public static void run()throws Exception{
        var root=Files.createTempDirectory("wasm-player-title");
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-title.hex")).replaceAll("\\s",""));
        var own=player(1,3);var region=CalciteV1AdmissionView.Region.forOwner(3,WORLD);
        var view=new CalciteV1PlayerView(List.of(own,player(2,7)),List.of(),null,List.of(),null,null);
        var packets=new ArrayList<byte[]>();
        var sends=new CalciteV1PlayerMessages(()->(id,b)->{check(id.equals(ID));packets.add(b);return true;});
        var expected=List.of(new PlayTitlePackets.Times(0,2,9),new PlayTitlePackets.Subtitle(new StringTag("")),
                new PlayTitlePackets.Title(new CompoundTag(Map.of("text",new StringTag("hello"),"color",new StringTag("#00ABCD")))),
                new PlayTitlePackets.Times(9,0,0),new PlayTitlePackets.Subtitle(new CompoundTag(Map.of(
                    "translate",new StringTag("title.test"),"fallback",new StringTag("backup")))),
                new PlayTitlePackets.Times(0,0,Integer.MAX_VALUE),new PlayTitlePackets.Clear(false),new PlayTitlePackets.Clear(true));
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),data,
                new CalciteV1GlobalTaskService(16),null,null,null,null,null,null,sends))){
            check(host.loadTrusted("titles",1,1,ChicoryEndpoint.module("titles",wasm),0).status()==0);
            host.start(0);
            var hex=Files.readAllLines(Path.of("../../src/test/resources/wire/titles-779.hex"),
                    java.nio.charset.StandardCharsets.US_ASCII).stream().limit(3).map(HexFormat.of()::parseHex).toList();
            for(int i=0;i<3;i++){
                host.changedWorld(region,view,own.identity().handle(),CalciteV1.Handle.make(3,1,1).raw(),WORLD,i);
                check(packets.size()==(i==2?22:11));
            }
            for(int i=0;i<packets.size();i++){
                if(i%11<8)check(PlayTitlePackets.decode(packets.get(i)).equals(expected.get(i%11)));
                else check(Arrays.equals(packets.get(i),hex.get(i%11-8)));
            }
            var value=NbtCodec.writeNetwork(new StringTag("abc"));
            check(CalciteV1Titles.read(value).bytes()==6);
            var more=new CompoundTag(Map.of("text",new StringTag("abc")));
            check(CalciteV1Titles.read(NbtCodec.writeNetwork(more)).bytes()==NbtCodec.writeNetwork(more).length);
            check(CalciteV1Titles.read(new byte[1_048_577]).status()==-1);
            check(CalciteV1Titles.read(new byte[]{0}).status()==-1);
            var large=new PacketWriter().u8(9).u8(8).i32(55_000);
            for(int i=0;i<55_000;i++)large.u16(0);
            check(CalciteV1Titles.read(large.toByteArray()).status()==-14);
            var limit=NbtCodec.DEFAULT_LIMITS;
            check(NbtCodec.readNetwork(value,limit,42).equals(new StringTag("abc")));
            try{NbtCodec.readNetwork(value,limit,41);throw new AssertionError();}catch(ProtocolException low){}
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory titles: times, optional normalized parts, unique recipient, reset, rollback and quota passed");
    }
}
