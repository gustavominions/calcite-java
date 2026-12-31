package calcite.world;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Locally owned, exactly sized native section append image. Nothing is
 * lent to a caller until the complete size proof has been consumed. */
final class SectionWireBuffer {
    private static final VarHandle LONG_BE=MethodHandles.byteArrayViewVarHandle(long[].class,ByteOrder.BIG_ENDIAN);
    private final byte[] bytes;
    private int at;

    SectionWireBuffer(int size){bytes=new byte[size];}
    void u8(int value){bytes[at++]=(byte)value;}
    void i16(int value){bytes[at++]=(byte)(value>>>8);bytes[at++]=(byte)value;}
    void i64(long value){LONG_BE.set(bytes,at,value);at+=Long.BYTES;}
    static int varIntSize(int value){
        int size=1;
        while((value&~127)!=0){size++;value>>>=7;}
        return size;
    }
    void varInt(int value){
        while((value&~127)!=0){u8((value&127)|128);value>>>=7;}
        u8(value);
    }
    /** Native FullPacked.write_aligned: widen 5..7-bit local slots
     * directly as reversed bytes inside each eight-slot big-endian word.
     * There is no intermediate eight-bit BitStorage or word-array clone. */
    void alignedBlocks(BitStorage storage){
        int bits=storage.bits(),per=64/bits,n=storage.capacity(),k=0,w=0;
        long mask=storage.mask();
        while(k<n){
            long packed=storage.wordAt(w++);int end=Math.min(n,k+per);
            for(;k<end;k++,packed>>>=bits)
                bytes[at+(k&~7)+7-(k&7)]=(byte)(packed&mask);
        }
        at+=n;
    }
    byte[] finish(){
        if(at!=bytes.length)throw new IllegalStateException("section image does not match its size");
        return bytes;
    }
}
