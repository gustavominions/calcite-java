package calcite.wire;

import java.io.*;
import java.util.*;
import java.util.zip.Deflater;

/** Outbound frame contract against the original writer, including operation boundaries and exact errors. */
public final class TcpFrameWriteBytesTest {
    public static void main(String[] args) throws Exception {
        var random = new Random(114323);
        for(int n:new int[]{0,1,2,7,64,127,128,255,256,257,8191,8192,8193,16_383,16_384,65_535,130_072,250_113}) {
            for(int shape=0;shape<3;shape++) {
                byte[] body = new byte[n];
                random.nextBytes(body);
                if(shape==1) Arrays.fill(body,(byte)0);
                if(shape==2) for(int j=0;j<n/2;j++) body[j]=(byte)(j%13);
                for(int threshold:new int[]{-1,0,256,n,n+1}) check(n,threshold,TcpFrameCodec.MAX_FRAME_BYTES,body);
                if(n>0) {
                    // Around the same real zlib size and the full envelope size.
                    int envelope=legacy(0,TcpFrameCodec.MAX_FRAME_BYTES,TcpFrameCodec.MAX_INFLATED_BYTES,body).getLast().length;
                    int compressed=envelope-new PacketWriter().varInt(body.length).size();
                    for(int cap:new int[]{compressed-1,compressed,compressed+1,envelope,envelope+1})
                        check(n,0,cap,body);
                }
            }
        }
        byte[] large = new byte[TcpFrameCodec.MAX_INFLATED_BYTES];
        check(large.length,0,TcpFrameCodec.MAX_FRAME_BYTES,large); // 4-byte inflated length
        check(large.length,-1,TcpFrameCodec.MAX_FRAME_BYTES,large); // body exceeds frame cap
        check(4,0,128,new byte[]{1,2,3,4}); // exact max inflated
        check(3,0,128,new byte[]{1,2,3,4}); // count violation before writing anything
        var body=new byte[2_110_000]; random.nextBytes(body);
        check(body.length,0,TcpFrameCodec.MAX_FRAME_BYTES,body);
        callbackFailures();
        System.out.println("TcpFrameWriteBytesTest: same zlib wire, exact bounds/errors, two original callbacks");
    }


    private static void check(int inflated,int threshold,int cap,byte[] body) throws IOException {
        inflated = inflated == 0 ? TcpFrameCodec.MAX_INFLATED_BYTES : inflated;
        byte[] untouched = body.clone();
        var codec = new TcpFrameCodec(threshold,cap,inflated);
        var sink = new WriteCalls();
        try {
            var prior=legacy(threshold,cap,inflated,body);
            codec.write(sink,body);
            require(sink.calls.size()==prior.size(),"callback count changed");
            for(int at=0;at<prior.size();at++) require(Arrays.equals(sink.calls.get(at),prior.get(at)),"frame bytes changed");
            if(threshold==TcpFrameCodec.DISABLED)
                require(sink.calls.getLast()==body,"uncompressed output no longer uses the caller packet");
            var contiguous=new ByteArrayOutputStream();
            for(byte[] part:sink.calls) contiguous.writeBytes(part);
            require(Arrays.equals(codec.read(new ByteArrayInputStream(contiguous.toByteArray())),body),"frame roundtrip changed");
        } catch (ProtocolException possible) {
            try {
                legacy(threshold,cap,inflated,body);
                throw new AssertionError("candidate rejected previously valid frame",possible);
            } catch (ProtocolException prior) {
                require(prior.getMessage().equals(possible.getMessage()),"wrong frame error: "+possible.getMessage());
                try {
                    codec.write(sink,body);
                    throw new AssertionError("candidate accepted a previously rejected frame");
                } catch (ProtocolException next) {
                    require(prior.getMessage().equals(next.getMessage()),"changed frame rejection");
                    require(sink.calls.isEmpty(),"invalid frame wrote a partial callback");
                }
            }
        }
        require(Arrays.equals(body,untouched),"caller-owned packet mutated");
    }

    private static List<byte[]> legacy(int threshold,int maxFrame,int maxInflated,byte[] packet)throws ProtocolException {
        if (packet.length==0||packet.length>maxInflated) throw new ProtocolException("invalid packet length "+packet.length);
        byte[] envelope;
        if(threshold==TcpFrameCodec.DISABLED) envelope=packet;
        else if(packet.length<threshold) envelope=new PacketWriter(packet.length+1).varInt(0).raw(packet).toByteArray();
        else {
            Deflater zlib=new Deflater();
            try {
                zlib.setInput(packet);zlib.finish();
                var compressed=new ByteArrayOutputStream(Math.min(packet.length,8192));
                byte[] block=new byte[8192];
                while(!zlib.finished()){
                    int n=zlib.deflate(block);
                    if(n==0&&!zlib.finished())throw new ProtocolException("zlib compressor stalled");
                    if((long)compressed.size()+n>maxFrame)throw new ProtocolException("compressed frame exceeds budget");
                    compressed.write(block,0,n);
                }
                envelope=new PacketWriter(compressed.size()+5).varInt(packet.length).raw(compressed.toByteArray()).toByteArray();
            } finally { zlib.end(); }
        }
        if(envelope.length>maxFrame)throw new ProtocolException("frame exceeds configured budget");
        return List.of(new PacketWriter(3).varInt(envelope.length).toByteArray(),envelope);
    }

    private static void callbackFailures() throws IOException {
        var codec=new TcpFrameCodec(1);
        byte[] packet=new byte[255]; Arrays.fill(packet,(byte)1);
        var expected=legacy(1,TcpFrameCodec.MAX_FRAME_BYTES,TcpFrameCodec.MAX_INFLATED_BYTES,packet);
        for(int failing:List.of(0,1)) {
            var fail=new WriteCalls(){
                @Override public void write(byte[] bytes)throws IOException{
                    super.write(bytes);
                    if(calls.size()==failing+1)throw new IOException("fixture write failure");
                }
            };
            try {
                codec.write(fail,packet);
                throw new AssertionError("stream failure swallowed");
            } catch(IOException observed) {
                require("fixture write failure".equals(observed.getMessage()),"changed output failure");
                require(fail.calls.size()==failing+1,"attempted extra writes after output failure");
                for(int i=0;i<fail.calls.size();i++)
                    require(Arrays.equals(fail.calls.get(i),expected.get(i)),"wrong bytes before output failure");
            }
        }
        var innerBody=new byte[]{7,42,8};
        var inner = new WriteCalls();
        var outer = new WriteCalls(){
            @Override public void write(byte[] bytes)throws IOException{
                super.write(bytes);
                if(calls.size()==1) codec.write(inner,innerBody);
            }
        };
        codec.write(outer,packet);
        require(Arrays.equals(outer.calls.getLast(),expected.getLast()),"reentrant call changed outer envelope");
        require(Arrays.equals(inner.calls.getLast(),legacy(1,TcpFrameCodec.MAX_FRAME_BYTES,
                TcpFrameCodec.MAX_INFLATED_BYTES,innerBody).getLast()),"reentrant call changed inner envelope");
    }

    private static class WriteCalls extends OutputStream {
        final List<byte[]> calls=new ArrayList<>();
        @Override public void write(byte[] part)throws IOException { calls.add(part); }
        @Override public void write(int value) { throw new AssertionError("new output callback"); }
    }

    private static void require(boolean yes,String reason) { if(!yes) throw new AssertionError(reason); }
}
