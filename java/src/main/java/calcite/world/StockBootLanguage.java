package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.CRC32;

/** The verified stock native LANGUAGE part, with a Java-local version/build
 * key. CRC diagnoses incomplete parts; only the independent pinned native
 * SHA-256 can authorize their exact payload. Lookup keeps the original MapN. */
final class StockBootLanguage {
    private static final int MAGIC=0x43534c31, VERSION=1;
    static final int ENDS=66_248,TEXTS=446_062,PART_BYTES=512_316,FILE_BYTES=PART_BYTES+48;
    private static final byte[] NATIVE_SHA=HexFormat.of().parseHex("eb1abfdcbcf65684952576ba1f921b460aeac6a3b303793a2e48ac631abba893");
    private static final long NATIVE_CRC=2_635_486_959L;
    private static final class Build {
        static final byte[] KEY=buildKey();
    }
    private StockBootLanguage(){}

    /** Only the already normalized stock owner supplies these rows, and
     * the result must be the pinned native part before it may be kept. */
    static byte[] encode(Map<String,String> words)throws IOException{
        var packed=PackedStockLanguage.ofVerified(words);
        var part=new PacketWriter(PART_BYTES).byteArray(packed.littleEndianEnds(),ENDS)
                .byteArray(packed.textBytes(),TEXTS).toByteArray();
        validatePart(part);
        return new PacketWriter(FILE_BYTES).i32(MAGIC).i32(VERSION).raw(key())
                .i32(part.length).i32((int)NATIVE_CRC).raw(part).toByteArray();
    }

    static Map<String,String> decode(byte[] file)throws IOException{
        // The file format key is independent of untrusted disk metadata.
        // Nothing from the header supplies a path or allocation size.
        if(file.length!=FILE_BYTES)throw new IOException("stock language cache size differs");
        var reader=new PacketReader(file);
        if(reader.i32()!=MAGIC||reader.i32()!=VERSION||!MessageDigest.isEqual(reader.bytes(32),key())
                ||reader.i32()!=PART_BYTES||Integer.toUnsignedLong(reader.i32())!=NATIVE_CRC)
            throw new IOException("stock language cache build/format differs");
        byte[] part=reader.bytes(PART_BYTES);reader.finish();validatePart(part);
        var nativeReader=new PacketReader(part);
        byte[] offsets=nativeReader.byteArray(ENDS),texts=nativeReader.byteArray(TEXTS);nativeReader.finish();
        if(offsets.length!=ENDS||texts.length!=TEXTS||offsets.length%8!=0)
            throw new IOException("stock language part layout differs");
        var ends=ByteBuffer.wrap(offsets).order(ByteOrder.LITTLE_ENDIAN);
        var words=new HashMap<String,String>(ENDS/6);int at=0,priorFrom=-1,priorEnd=-1;
        while(ends.hasRemaining()){
            int textAt=ends.getInt(),end=ends.getInt();
            if(textAt<at||end<textAt||end>texts.length)throw new IOException("stock language text range differs");
            if(priorFrom>=0&&Arrays.compareUnsigned(texts,priorFrom,priorEnd,texts,at,textAt)>=0)
                throw new IOException("stock language order differs");
            // The part's bytes (including all UTF-8) are the already
            // authenticated native fixture, not unchecked disk text.
            String name=new String(texts,at,textAt-at,StandardCharsets.UTF_8);
            String word=new String(texts,textAt,end-textAt,StandardCharsets.UTF_8);
            if(words.putIfAbsent(name,word)!=null)throw new IOException("duplicate stock language key");
            priorFrom=at;priorEnd=textAt;at=end;
        }
        if(at!=texts.length||words.size()!=ENDS/8)throw new IOException("stock language part ending differs");
        return Map.copyOf(words);
    }

    private static void validatePart(byte[] part)throws IOException{
        if(part.length!=PART_BYTES||!MessageDigest.isEqual(NATIVE_SHA,digest().digest(part)))
            throw new IOException("stock language differs from pinned native part");
        var crc=new CRC32();crc.update(part);
        if(crc.getValue()!=NATIVE_CRC)throw new IOException("stock language checksum differs");
    }

    private static byte[] key()throws IOException{
        if(Build.KEY==null)throw new IOException("stock language cache build unavailable");
        return Build.KEY;
    }

    /** A change to the relevant source codec/normalizer or part format
     * invalidates the local copy, without trusting the build's filename. */
    private static byte[] buildKey(){
        var sha=digest();
        for(Class<?> type:List.of(StockBootLanguage.class,EnvironmentAssets.class,PackedStockLanguage.class,
                JsonReader.class,JsonReader.NumberToken.class,PacketReader.class,PacketWriter.class)){
            String name=type.getName().replace('.','/')+".class";
            sha.update(name.getBytes(StandardCharsets.US_ASCII));sha.update((byte)0);
            try(var stream=type.getResourceAsStream("/"+name)){
                if(stream==null)return null;
                byte[] raw=stream.readNBytes((1<<20)+1);
                if(raw.length>1<<20)return null;
                sha.update(ByteBuffer.allocate(4).putInt(raw.length).array());sha.update(raw);
            }catch(IOException unreadable){return null;}
        }
        return sha.digest();
    }
    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
}
