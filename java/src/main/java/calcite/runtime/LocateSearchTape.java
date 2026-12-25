package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.ChunkPos;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/** Tag 80 payload from server.link.locate_came; contains no clocks or disk lookups of its own. */
public final class LocateSearchTape {
    private LocateSearchTape() {}
    public enum Stage { ASKED, ANSWERED, READS }
    public sealed interface Came permits Late,Found {}
    public enum Late implements Came { INSTANCE }
    public record Scan(ChunkPos column,boolean stored,boolean failed,boolean unavailable,
                       Optional<NbtCodec.Tag> structures,List<ReplayInputTape.LogLine> lines) {
        public Scan {
            Objects.requireNonNull(column); Objects.requireNonNull(structures); lines=List.copyOf(lines);
            if(unavailable&&(!failed||structures.isPresent()))throw new IllegalArgumentException("inconsistent unavailable scan");
            if(failed&&structures.orElse(null) instanceof NbtCodec.StringTag t&&t.value().equals("StorageProviderException")){
                unavailable=true;structures=Optional.empty();
            }
        }
    }
    public record Found(Optional<BlockPos> at,Optional<ChunkPos> chunk,String structure,int biome,
                        boolean invalid,boolean placed,OptionalLong stoppedAt,List<String> missing,
                        List<String> problems,long nanos,List<ReplayInputTape.LogLine> logged,
                        List<ChunkPos> reads,List<Scan> scans) implements Came {
        public Found {
            Objects.requireNonNull(at); Objects.requireNonNull(chunk); Objects.requireNonNull(structure);
            Objects.requireNonNull(stoppedAt); missing=List.copyOf(missing); problems=List.copyOf(problems);
            logged=List.copyOf(logged); reads=List.copyOf(reads); scans=List.copyOf(scans);
        }
    }
    static byte[] key(Stage stage,int index){
        if(index<0)throw new IllegalArgumentException("negative locate stage index");
        return new PacketWriter(6).u8(stage.ordinal()).varInt(index).toByteArray();
    }
    static byte[] encode(byte[] key,Came came)throws IOException{
        var w=new PacketWriter().raw(key).bool(came instanceof Found);
        if(came instanceof Found f){
            w.bool(f.at.isPresent()); f.at.ifPresent(p->w.varInt(p.x()).varInt(p.y()).varInt(p.z()));
            w.bool(f.chunk.isPresent()); f.chunk.ifPresent(p->pos(w,p));
            text(w,f.structure); w.varInt(f.biome).bool(f.invalid).bool(f.placed).bool(f.stoppedAt.isPresent());
            f.stoppedAt.ifPresent(w::varLong); strings(w,f.missing); strings(w,f.problems); w.varLong(f.nanos); lines(w,f.logged);
            w.varInt(f.reads.size()); for(var p:f.reads)pos(w,p);
            w.varInt(f.scans.size()); for(var scan:f.scans){
                pos(w,scan.column);
                var tag=scan.unavailable?Optional.<NbtCodec.Tag>of(new NbtCodec.StringTag("StorageProviderException")):scan.structures;
                var s=new PacketWriter().u8((tag.isPresent()?1:0)|(scan.stored?2:0)|(scan.failed?4:0));
                lines(s,scan.lines); if(tag.isPresent())s.raw(NbtCodec.writeNamed(new NbtCodec.Named("",tag.get())));
                w.byteArray(s.toByteArray(),Integer.MAX_VALUE);
            }
        }
        return w.toByteArray();
    }
    static Came decode(byte[] body,int skip)throws IOException{
        var r=new PacketReader(body); r.bytes(skip);
        if(!r.bool()){r.finish();return Late.INSTANCE;}
        var at=r.bool()?Optional.of(new BlockPos(r.varInt(),r.varInt(),r.varInt())):Optional.<BlockPos>empty();
        var chunk=r.bool()?Optional.of(pos(r)):Optional.<ChunkPos>empty();
        String structure=text(r); int biome=r.varInt(); boolean invalid=r.bool(),placed=r.bool();
        var stop=r.bool()?OptionalLong.of(r.varLong()):OptionalLong.empty();
        var missing=strings(r); var problems=strings(r); long nanos=r.varLong(); var logged=lines(r);
        int n=r.count(r.remaining()/2);var reads=new ArrayList<ChunkPos>(); for(int i=0;i<n;i++)reads.add(pos(r));
        int m=r.count(r.remaining()/5);var scans=new ArrayList<Scan>(); for(int i=0;i<m;i++){
            var p=pos(r);var s=new PacketReader(r.byteArray(r.remaining()));
            int flags=s.u8();if(flags>7)throw new ProtocolException("invalid locate scan flags "+flags);
            var logs=lines(s); boolean failed=(flags&4)!=0;
            var tag=(flags&1)!=0?Optional.of(NbtCodec.readNamedPrefix(s,NbtCodec.DEFAULT_LIMITS).tag()):Optional.<NbtCodec.Tag>empty();
            // Native read_scan consumes its own length-delimited body; ignored tails never become later records.
            boolean unavailable=failed&&tag.orElse(null) instanceof NbtCodec.StringTag t&&t.value().equals("StorageProviderException");
            scans.add(new Scan(p,(flags&2)!=0,failed,unavailable,unavailable?Optional.empty():tag,logs));
        }
        r.finish();return new Found(at,chunk,structure,biome,invalid,placed,stop,missing,problems,nanos,logged,reads,scans);
    }
    private static void pos(PacketWriter w,ChunkPos p){w.varInt(p.x()).varInt(p.z());}
    private static ChunkPos pos(PacketReader r)throws IOException{return new ChunkPos(r.varInt(),r.varInt());}
    private static void text(PacketWriter w,String s){w.byteArray(s.getBytes(StandardCharsets.UTF_8),Integer.MAX_VALUE);}
    private static String text(PacketReader r)throws IOException{
        var bytes=r.byteArray(r.remaining());
        try{return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException bad){return "";} // server.link.text
    }
    private static void strings(PacketWriter w,List<String> values){bounded(w,values.size()); for(var s:values)text(w,s);}
    private static List<String> strings(PacketReader r)throws IOException{
        int n=r.count(Math.min(1048576,r.remaining()));var out=new ArrayList<String>();for(int i=0;i<n;i++)out.add(text(r));return out;
    }
    private static void bounded(PacketWriter w,int n){
        if(n>1048576)throw new IllegalArgumentException("too many locate entries");w.varInt(n);
    }
    private static void lines(PacketWriter w,List<ReplayInputTape.LogLine> values){
        bounded(w,values.size());
        for(var l:values){w.u8(l.level()).bool(l.thread()!=null);if(l.thread()!=null)text(w,l.thread());text(w,l.message());}
    }
    private static List<ReplayInputTape.LogLine> lines(PacketReader r)throws IOException{
        int n=r.count(Math.min(1048576,r.remaining()/3));var out=new ArrayList<ReplayInputTape.LogLine>();
        for(int i=0;i<n;i++){
            int level=r.u8();if(level>2)throw new ProtocolException("invalid locate log level "+level);
            String thread=r.bool()?text(r):null;out.add(new ReplayInputTape.LogLine(level,thread,text(r)));
        }
        return out;
    }
}
