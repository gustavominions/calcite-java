package calcite.world;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Native BlockContainer.Sub4 word layouts: 64/32/21 indices per long.
 * Storage is internal; ordinary disk/wire always widens to 256 nibbled longs. */
final class Sub4BlockWords {
    private static final int N=4096;
    private Sub4BlockWords(){}
    static int width(int count){return count<=2?1:count<=4?2:3;}

    private static final long LOW1=0x1111111111111111L,LOW2=0x3333333333333333L,LOW3=0x7777777777777777L;
    private static final long MASK48=(1L<<48)-1,MASK42=(1L<<42)-1,THREE_LANES2=0x36db6db6db6db6dbL;
    /** Only valid freshly packed 4-bit input; retain the old path rather than
     * truncating a malformed index or accepting a different word length.
     * Java 21 compress/expand are the native SWAR transform's packed bit
     * equivalent (PEXT/PDEP on a supporting JVM/CPU, portable otherwise). */
    static BitStorage narrow(int count,long[] source){
        if(count<2||count>8||source.length!=256)return null;
        int bits=width(count);
        long high=~(((1L<<bits)-1)*LOW1);
        // Non-power-of-two key counts still reject an index in an unused
        // representable lane. The high bit per nibble prevents lane borrow.
        long limit=count*LOW1;
        long[] out=new long[bits==1?64:bits==2?128:196];
        if(bits==1){
            for(int w=0;w<64;w++){
                long a=source[w*4],b=source[w*4+1],c=source[w*4+2],d=source[w*4+3];
                if(((a|b|c|d)&high)!=0)return null;
                out[w]=Long.compress(a,LOW1)|(Long.compress(b,LOW1)<<16)|(Long.compress(c,LOW1)<<32)|(Long.compress(d,LOW1)<<48);
            }
        }else if(bits==2){
            for(int w=0;w<128;w++){
                long a=source[w*2],b=source[w*2+1];if(((a|b)&high)!=0||count<4&&(!within(a,limit)||!within(b,limit)))return null;
                out[w]=Long.compress(a,LOW2)|(Long.compress(b,LOW2)<<32);
            }
        }else{
            long acc=0;int used=0,w=0;
            for(long word:source){
                if((word&high)!=0||count<8&&!within(word,limit))return null;
                long packed=Long.compress(word,LOW3);acc|=packed<<used;used+=48;
                if(used>=63){out[w++]=acc&Long.MAX_VALUE;used-=63;acc=used==0?0:packed>>>(48-used);}
            }
            if(used!=0)out[w]=acc;
        }
        return BitStorage.take(bits,N,out);
    }

    private static boolean within(long word,long limit){return (((word|0x8888888888888888L)-limit)&0x8888888888888888L)==0;}

    /** Append-only native local slot growth. No repacking/reordering of the
     * palette on 1→2,2→3,3→4 promotions. */
    static BitStorage widen(BitStorage storage){
        int old=storage.bits();
        if(old==1){
            long[] out=new long[128];
            for(int w=0;w<64;w++){long s=storage.wordAt(w);out[w*2]=Long.expand(s&0xffffffffL,0x5555555555555555L);out[w*2+1]=Long.expand(s>>>32,0x5555555555555555L);}
            return BitStorage.take(2,N,out);
        }
        if(old==2){
            long[] out=new long[196];int sw=0,shift=0;
            for(int w=0;w<195;w++){
                long packed=storage.wordAt(sw)>>>shift;int left=64-shift;
                if(left<42){packed|=storage.wordAt(++sw)<<left;shift=42-left;}
                else{shift+=42;if(shift==64){sw++;shift=0;}}
                out[w]=Long.expand(packed&MASK42,THREE_LANES2);
            }
            out[195]=(storage.wordAt(sw)>>>shift)&3;
            return BitStorage.take(3,N,out);
        }
        if(old==3)return BitStorage.take(4,N,words4(storage));
        throw new IllegalArgumentException("not a sub-four block storage");
    }
    @FunctionalInterface private interface WordSink{void accept(long word)throws IOException;}
    private static void four(BitStorage storage,WordSink sink)throws IOException{
        int bits=storage.bits();
        if(bits==1){
            for(int w=0;w<64;w++){long s=storage.wordAt(w);for(int shift=0;shift<64;shift+=16)sink.accept(Long.expand((s>>>shift)&0xffffL,LOW1));}
        }else if(bits==2){
            for(int w=0;w<128;w++){long s=storage.wordAt(w);sink.accept(Long.expand(s&0xffffffffL,LOW2));sink.accept(Long.expand(s>>>32,LOW2));}
        }else if(bits==3){
            int sw=0,shift=0;
            for(int w=0;w<256;w++){
                long packed=storage.wordAt(sw)>>>shift;int left=63-shift;
                if(left<48){packed|=storage.wordAt(++sw)<<left;shift=48-left;}
                else{shift+=48;if(shift==63){sw++;shift=0;}}
                sink.accept(Long.expand(packed&MASK48,LOW3));
            }
        }else throw new IllegalArgumentException("not a sub-four block storage");
    }
    static long[] words4(BitStorage storage){
        long[] out=new long[256];
        try{four(storage,new WordSink(){int at;public void accept(long word){out[at++]=word;}});}
        catch(IOException impossible){throw new UncheckedIOException(impossible);}
        return out;
    }
    static void write4(BitStorage storage,DataOutputStream out)throws IOException{four(storage,out::writeLong);}
    static void write4(BitStorage storage,SectionWireBuffer out){
        try{four(storage,out::i64);}
        catch(IOException impossible){throw new UncheckedIOException(impossible);}
    }
}
