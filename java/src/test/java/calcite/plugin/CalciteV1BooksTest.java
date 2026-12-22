package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.util.*;

public final class CalciteV1BooksTest {
    private static void check(boolean v){if(!v)throw new AssertionError();}
    private static CompoundTag book(String author){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:written_book"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:written_book_content",new CompoundTag(Map.of(
                "title",new StringTag("Guide"),"author",new StringTag(author),"pages",new ListTag(8,List.of(new StringTag("Page"))),
                "resolved",new ByteTag((byte)1)))))));
    }
    private static byte[] padded(int bytes)throws Exception{
        var fields=new LinkedHashMap<>(book("Gems").children());fields.put("padding",new ByteArrayTag(new byte[0]));
        int size=NbtCodec.writeNetwork(new CompoundTag(fields)).length;
        fields.put("padding",new ByteArrayTag(new byte[bytes-size]));return NbtCodec.writeNetwork(new CompoundTag(fields));
    }
    public static void main(String[] args)throws Exception{
        byte[] sample=NbtCodec.writeNetwork(book("Gems"));var parsed=CalciteV1Books.read(sample);
        check(parsed.status()==0&&parsed.charge()>=Math.max(sample.length,parsed.book().size()));
        check(CalciteV1Books.read(NbtCodec.writeNetwork(book("x".repeat(32768)))).status()==-1);
        check(CalciteV1Books.read(new byte[1_048_577]).status()==-1);
        check(CalciteV1Books.read(NbtCodec.writeNetwork(new StringTag("not a stack"))).status()==-1);
        check(CalciteV1Books.read(Arrays.copyOf(sample,sample.length+1)).status()==-14);
        var raw=CalciteV1.Handle.make(1,1,1).raw();long world=CalciteV1.Handle.make(3,0,1).raw();
        var uuid=new UUID(27,1);
        var player=new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(raw,"book",uuid),world,0,64,0,0,0,
                new CalciteV1PlayerView.WireName(new byte[0],0),0,3,0,0,"",false);
        var players=new CalciteV1PlayerView(List.of(player),List.of(),null,List.of(),null,null);
        var admission=new CalciteV1AdmissionView(CalciteV1AdmissionView.Region.forOwner(3,world),null);
        var ctx=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,1,1),65,1);
        var owner=new PreparedCohortService.PluginPlayers(){
            public Optional<PreparedCohortService.PluginBook> book(UUID player){return Optional.of(b->{throw new AssertionError("discarded");});}
            public Optional<PlayJoinPackets.Abilities> abilities(UUID player){throw new AssertionError();}
            public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID player){throw new AssertionError();}
            public boolean mode(UUID player,PlayJoinPackets.GameMode mode){throw new AssertionError();}
            public boolean abilities(UUID player,PlayJoinPackets.Abilities a){throw new AssertionError();}
        };
        var service=new CalciteV1PlayerControls(()->owner);
        for(int extra=0;extra<2;extra++){
            var padded=padded((1<<20)-256+extra);check(CalciteV1Books.read(padded).charge()==padded.length);
            var arguments=List.of(new CalciteV1HostServices.Argument("handle:player",raw,new byte[0]),
                    new CalciteV1HostServices.Argument("bytes",0,padded));
            try(var tx=service.begin("book",ctx,null,players,admission)){
                for(int i=0;i<8-extra;i++)check(tx.invoke(189,arguments).status()==0);
                check(tx.invoke(189,arguments).status()==-15);tx.finish(false);
            }
        }
        System.out.println("Stock book: native invalid author, strict NBT, reserve overhead and 8 MiB boundary");
    }
}
