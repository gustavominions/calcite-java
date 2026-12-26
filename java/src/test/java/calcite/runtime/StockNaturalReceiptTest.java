package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.wire.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.random.RandomGenerator;

public final class StockNaturalReceiptTest {
    static final String DIM="minecraft:the_nether";
    static final ChunkPos COLUMN=new ChunkPos(-2,3);
    static final BlockPos AT=new BlockPos(-30,64,49);
    static final ChunkDistanceManager.Demand DEMAND=new ChunkDistanceManager.Demand(7,8);
    record Draws(int x,float f,double d,UUID uuid){}
    public static void main(String[]args)throws Exception{
        Path dir=Files.createTempDirectory("natural-audit"),log=dir.resolve("natural.input");
        try{
            Draws expected;
            try(var tape=ReplayInputTape.recordStockViewAudit(log)){
                tape.tick(11);
                var audit=begin(tape,DEMAND);var source=audit.legacy(new Random(873));
                var site=audit.site("minecraft:zombie",AT);
                expected=new Draws(source.nextInt(17),source.nextFloat(),source.nextDouble(),audit.uuid(site,UUID::randomUUID));
                audit.allocation(site,new StockEntityIds().getAsInt(),expected.uuid(),OptionalLong.empty());
                if(audit.halloween(site,()->true)!=true)throw new AssertionError("calendar input changed");
                audit.end();
            }
            RandomGenerator unavailable=new RandomGenerator(){
                public long nextLong(){throw new AssertionError("replay entropy source touched");}
                public int nextInt(int n){throw new AssertionError("replay bounded source touched");}
                public float nextFloat(){throw new AssertionError("replay float source touched");}
                public double nextDouble(){throw new AssertionError("replay double source touched");}
            };
            try(var tape=ReplayInputTape.replay(log)){
                tape.replayTicks((now,in)->{
                    var audit=begin(in,DEMAND);var source=audit.legacy(unavailable);
                    var site=audit.site("minecraft:zombie",AT);
                    var actual=new Draws(source.nextInt(17),source.nextFloat(),source.nextDouble(),
                            audit.uuid(site,()->{throw new AssertionError("replayed fresh UUID");}));
                    if(!expected.equals(actual))throw new AssertionError("entropy differs");
                    audit.allocation(site,new StockEntityIds().getAsInt(),actual.uuid(),OptionalLong.empty());
                    if(!audit.halloween(site,()->{throw new AssertionError("local date read during replay");}))throw new AssertionError("calendar differs");
                    audit.end();
                });
                if(tape.differences()!=0)throw new AssertionError("natural tape differs");
            }
            try(var tape=ReplayInputTape.replay(log)){
                try{tape.replayTicks((now,in)->begin(in,DEMAND).legacy(unavailable).nextInt(18));
                    throw new AssertionError("wrong bounded call accepted");
                }catch(UncheckedIOException invalid){if(!invalid.getCause().getMessage().contains("different natural owner input"))throw invalid;}
            }
            try(var tape=ReplayInputTape.replay(log)){
                try{
                    tape.replayTicks((now,in)->{
                        var audit=begin(in,DEMAND);var source=audit.legacy(unavailable);
                        source.nextInt(17);source.nextFloat();source.nextDouble();
                        var site=audit.site("minecraft:zombie",AT);
                        var uuid=audit.uuid(site,()->{throw new AssertionError("fresh UUID");});
                        var ids=new StockEntityIds();ids.getAsInt();
                        audit.allocation(site,ids.getAsInt(),uuid,OptionalLong.empty());
                    });
                    throw new AssertionError("fabricated entity identity accepted");
                }catch(IllegalStateException invalid){if(!invalid.getMessage().contains("different actual natural owner receipt"))throw invalid;}
            }
            try(var tape=ReplayInputTape.replay(log)){
                try{
                    tape.replayTicks((now,in)->{
                        var audit=begin(in,new ChunkDistanceManager.Demand(7,9));var source=audit.legacy(unavailable);
                        source.nextInt(17);source.nextFloat();source.nextDouble();
                        audit.uuid(audit.site("minecraft:zombie",AT),()->{throw new AssertionError("fresh UUID");});
                    });throw new AssertionError("wrong demand identity accepted");
                }catch(UncheckedIOException invalid){if(!invalid.getCause().getMessage().contains("different natural owner input"))throw invalid;}
            }
            invalidInput(dir.resolve("bad-int"),StockNaturalReceipt.Kind.INT,new PacketWriter().varInt(17).toByteArray(),
                    new PacketWriter().varInt(17).toByteArray(),audit->audit.legacy(unavailable).nextInt(17));
            invalidInput(dir.resolve("bad-float"),StockNaturalReceipt.Kind.FLOAT,new byte[0],
                    new PacketWriter().f32(Float.NaN).toByteArray(),audit->audit.legacy(unavailable).nextFloat());
            invalidInput(dir.resolve("bad-double"),StockNaturalReceipt.Kind.DOUBLE,new byte[0],
                    new PacketWriter().f64(1).toByteArray(),audit->audit.legacy(unavailable).nextDouble());
            var site=new StockNaturalAudit.Site("minecraft:zombie",AT,7,8);
            invalidInput(dir.resolve("bad-uuid"),StockNaturalReceipt.Kind.UUID,site.key(),
                    new PacketWriter().uuid(new UUID(0,0)).toByteArray(),audit->audit.uuid(site,()->{throw new AssertionError("fresh UUID");}));
            var receipt=new StockNaturalReceipt(DIM,11,1,StockNaturalReceipt.Kind.INT,new PacketWriter().varInt(17).toByteArray(),new PacketWriter().varInt(2).toByteArray());
            var b=receipt.encode();
            if(!StockNaturalReceipt.decode(b).sameInput(receipt))throw new AssertionError("codec roundtrip");
            for(int i=0;i<b.length;i++)bad(Arrays.copyOf(b,i));bad(Arrays.copyOf(b,b.length+1));
            System.out.println("bounded legacy natural draw inputs exact; invalid ranges/UUID, actual holder/epoch/ID mismatch and unexpected entropy refused");
        }finally{Files.deleteIfExists(log);Files.delete(dir);}
    }
    private static void invalidInput(Path log,StockNaturalReceipt.Kind kind,byte[] key,byte[] value,
                                     java.util.function.Consumer<StockNaturalAudit> consume)throws Exception{
        try{
            try(var tape=ReplayInputTape.recordStockViewAudit(log)){
                tape.tick(11);begin(tape,DEMAND);tape.stockNatural(new StockNaturalReceipt(DIM,11,2,kind,key,value));
            }
            try(var tape=ReplayInputTape.replay(log)){
                try{tape.replayTicks((now,in)->consume.accept(begin(in,DEMAND)));throw new AssertionError("invalid input accepted");}
                catch(UncheckedIOException invalid){if(!invalid.getCause().getMessage().contains("invalid"))throw invalid;}
            }
        }finally{Files.deleteIfExists(log);}
    }
    private static StockNaturalAudit begin(ReplayInputTape tape,ChunkDistanceManager.Demand demand){
        var audit=new StockNaturalAudit(tape,DIM,c->demand);
        audit.begin(11,StockNaturalAudit.Route.LEGACY_SPAWNS,289,1,List.of(COLUMN),Set.of(COLUMN),Set.of(COLUMN));return audit;
    }
    private static void bad(byte[] b)throws Exception{try{StockNaturalReceipt.decode(b);throw new AssertionError("damaged receipt accepted");}catch(ProtocolException expected){}}
}
