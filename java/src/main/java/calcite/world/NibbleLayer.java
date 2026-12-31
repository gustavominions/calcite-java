package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/** One 16³ light section, y/z/x ordering and the low nibble first; port of world/light.calx. */
public final class NibbleLayer {
    public static final int SIZE = 4096;
    public static final int BYTE_SIZE = SIZE / 2;
    private int fill;
    private byte[] bytes;
    // CAL-1820: horizontally uniform sections need only one nibble per Y.
    // A nonuniform voxel edit expands this owner-local image, not its copies.
    private byte[] slices;
    // Native SlicedLight for sections with mixed planes. The packed image is
    // immutable, so copy-on-write owners may share it until a voxel edit.
    private SparseRows sparse;

    private record SparseRows(int zeroMask, int fullMask, byte[] data) {
        int get(int index) {
            int bit = 1 << (index >>> 8);
            if ((zeroMask & bit) != 0) return 0;
            if ((fullMask & bit) != 0) return 15;
            int row = Integer.bitCount((bit - 1) & ~(zeroMask | fullMask));
            int at = (row << 7) | ((index >>> 1) & 127);
            return (data[at] >>> ((index & 1) << 2)) & 15;
        }
        byte[] expand() {
            byte[] out = new byte[BYTE_SIZE];
            int from = 0;
            for (int y = 0; y < 16; y++) {
                int bit = 1 << y, start = y << 7;
                if ((fullMask & bit) != 0) Arrays.fill(out, start, start + 128, (byte) 0xff);
                else if ((zeroMask & bit) == 0) {
                    System.arraycopy(data, from, out, start, 128);
                    from += 128;
                }
            }
            return out;
        }
    }
    /** Native CompactLayer immutable value. The existing horizontal case
     * stays a 16-nibble Java representation. Raw short layers are retained
     * as supplied; a full raw layer uses native uniform/slice classification.
     * No mutable owner bytes escape and wire expansion never changes this image. */
    static final class Snapshot {
        enum Form { UNIFORM, SLICED, RAW, HORIZONTAL }
        private static final byte[] ZERO_ROW=new byte[128],FULL_ROW=new byte[128];
        // The common sixteen uniform nibble bodies are immutable constants.
        // A raw uniform byte with unlike nibbles stays exact, too.
        private static final Snapshot[] UNIFORMS=new Snapshot[256];
        private static final byte[][] NIBBLE_BYTES=new byte[16][];
        static {
            Arrays.fill(FULL_ROW,(byte)255);
            for(int i=0;i<UNIFORMS.length;i++)UNIFORMS[i]=new Snapshot(Form.UNIFORM,i,null,null);
            for(int i=0;i<16;i++){
                NIBBLE_BYTES[i]=new byte[BYTE_SIZE];
                Arrays.fill(NIBBLE_BYTES[i],(byte)(i*17));
            }
        }
        private final Form form;
        private final int uniform;
        private final byte[] data;
        private final SparseRows sparse;
        private Snapshot(Form form,int uniform,byte[] data,SparseRows sparse){
            this.form=form;this.uniform=uniform;this.data=data;this.sparse=sparse;
        }

        /** Public codec inputs first detach their caller's array. */
        static Snapshot raw(byte[] bytes){
            if(bytes.length>BYTE_SIZE)throw new IllegalArgumentException("light layer too long");
            return freeze(bytes.clone(),true);
        }

        /** Held NibbleLayer bytes are owner-local; never retain them unless
         * the caller handed over a private detached array. */
        private static Snapshot freeze(byte[] bytes,boolean owned){
            if(bytes.length==BYTE_SIZE){
                if(Arrays.mismatch(bytes,0,BYTE_SIZE-1,bytes,1,BYTE_SIZE)<0)
                    return UNIFORMS[bytes[0]&255];
                int zero=0,full=0;
                for(int y=0;y<16;y++){
                    int at=y<<7,first=bytes[at]&255;
                    if(first==0&&Arrays.mismatch(bytes,at,at+128,ZERO_ROW,0,128)<0)zero|=1<<y;
                    else if(first==255&&Arrays.mismatch(bytes,at,at+128,FULL_ROW,0,128)<0)full|=1<<y;
                }
                int skipped=Integer.bitCount(zero|full);
                if(skipped>=2){
                    byte[] mixed=new byte[(16-skipped)<<7];int to=0;
                    for(int y=0;y<16;y++)if(((zero|full)&(1<<y))==0){
                        System.arraycopy(bytes,y<<7,mixed,to,128);to+=128;
                    }
                    return new Snapshot(Form.SLICED,0,null,new SparseRows(zero,full,mixed));
                }
            }
            return new Snapshot(Form.RAW,0,owned?bytes:bytes.clone(),null);
        }
        Form form(){return form;}
        int storedBytes(){return switch(form){case UNIFORM->0;case RAW,HORIZONTAL->data.length;case SLICED->sparse.data.length;};}
        int zeroMask(){return sparse==null?0:sparse.zeroMask;}
        int fullMask(){return sparse==null?0:sparse.fullMask;}
        private byte[] wireBytes(){
            return switch(form){
                case RAW->data;
                case SLICED->sparse.expand();
                case UNIFORM->{
                    if(uniform%17==0)yield NIBBLE_BYTES[uniform/17];
                    byte[] out=new byte[BYTE_SIZE];Arrays.fill(out,(byte)uniform);yield out;
                }
                case HORIZONTAL->{
                    byte[] out=new byte[BYTE_SIZE];
                    for(int y=0;y<16;y++)Arrays.fill(out,y<<7,(y+1)<<7,(byte)(data[y]*17));
                    yield out;
                }
            };
        }
        byte[] copyBytes(){
            // Expanded sparse/horizontal and unlike-nibble uniform arrays
            // are already private; otherwise copy the retained immutable bytes.
            byte[] out=wireBytes();
            return form==Form.RAW||form==Form.UNIFORM&&uniform%17==0?out.clone():out;
        }
        void write(calcite.wire.PacketWriter writer){
            // PacketWriter copies into its output. Its existing byte-array
            // framing and length bound are still used for every representation.
            writer.byteArray(wireBytes(),BYTE_SIZE);
        }
    }

    Snapshot packetSnapshot(){
        if(bytes!=null)return Snapshot.freeze(bytes,false);
        if(slices!=null)return new Snapshot(Snapshot.Form.HORIZONTAL,0,slices.clone(),null);
        if(sparse!=null)return new Snapshot(Snapshot.Form.SLICED,0,null,sparse);
        return Snapshot.UNIFORMS[fill*17];
    }

    // An explicitly supplied all-zero array was present on disk/the wire, not absent.
    private boolean explicitZero;

    public NibbleLayer(int value) { fillWith(value); }
    public static NibbleLayer fromBytes(byte[] bytes) {
        if (bytes.length != BYTE_SIZE) throw new IllegalArgumentException("light data must have 2048 bytes");
        NibbleLayer layer = new NibbleLayer(0);
        layer.bytes = bytes.clone();
        layer.compact();
        return layer;
    }
    public static int index(int x, int y, int z) {
        Objects.checkIndex(x, 16); Objects.checkIndex(y, 16); Objects.checkIndex(z, 16);
        return y << 8 | z << 4 | x;
    }
    public int get(int x, int y, int z) { return get(index(x, y, z)); }
    public int get(int index) {
        Objects.checkIndex(index, SIZE);
        if (bytes != null) return (bytes[index >>> 1] >>> ((index & 1) << 2)) & 15;
        if (slices != null) return slices[index >>> 8];
        return sparse == null ? fill : sparse.get(index);
    }
    public void set(int x, int y, int z, int value) { set(index(x, y, z), value); }
    public void set(int index, int value) {
        Objects.checkIndex(index, SIZE);
        materialize();
        int shift = (index & 1) << 2;
        int pos = index >>> 1;
        bytes[pos] = (byte) ((bytes[pos] & ~(15 << shift)) | ((value & 15) << shift));
    }
    public void setSlice(int y, int value) {
        Objects.checkIndex(y, 16);
        if (slices != null) { slices[y] = (byte) (value & 15); return; }
        materialize();
        Arrays.fill(bytes, y * 128, (y + 1) * 128, (byte) ((value & 15) * 17));
    }
    public void fillWith(int value) {
        if ((value & ~15) != 0) throw new IllegalArgumentException("light fill must be a nibble");
        fill = value; bytes = null; slices = null; sparse = null; explicitZero = false;
    }
    public boolean isEmpty() { return bytes == null && slices == null && sparse == null && fill == 0 && !explicitZero; }
    public boolean hasLight() {
        if (sparse != null) return sparse.fullMask != 0 || sparse.data.length != 0;
        if (bytes == null && slices == null) return fill != 0;
        for (byte value : bytes == null ? slices : bytes) if (value != 0) return true;
        return false;
    }
    public byte[] toBytes() {
        if (bytes != null) return bytes.clone();
        if (sparse != null) return sparse.expand();
        byte[] out = new byte[BYTE_SIZE];
        if (slices != null) {
            for (int y = 0; y < 16; y++)
                Arrays.fill(out, y * 128, (y + 1) * 128, (byte) (slices[y] * 17));
        } else if (fill != 0) Arrays.fill(out, (byte) (fill * 17));
        return out;
    }
    /** Native even_layer proof on the actual owner-visible layer.
     * Fill and horizontal representations are already proven; sparse
     * rows have at least one real mixed plane. Dense live rows are checked
     * once, including the low/high nibble equality. */
    boolean copyHorizontalRows(byte[] into,int offset){
        Objects.checkFromIndexSize(offset,16,into.length);
        if(slices!=null){System.arraycopy(slices,0,into,offset,16);return true;}
        if(sparse!=null)return false;
        if(bytes==null){Arrays.fill(into,offset,offset+16,(byte)fill);return true;}
        for(int y=0;y<16;y++){
            int start=y<<7,row=bytes[start]&255,nibble=row&15;
            if(row!=nibble*17)return false;
            for(int i=start+1;i<start+128;i++)if((bytes[i]&255)!=row)return false;
            into[offset+y]=(byte)nibble;
        }
        return true;
    }

    public NibbleLayer copy() {
        NibbleLayer result = new NibbleLayer(fill);
        result.explicitZero = explicitZero;
        result.bytes = bytes == null ? null : bytes.clone();
        result.slices = slices == null ? null : slices.clone();
        result.sparse = sparse;
        return result;
    }

    // CAL-3084: detach and compact the last light for a saved-only section
    // before retaining it. Existing visible/queued snapshots stay untouched.
    NibbleLayer compactedCopy() {
        NibbleLayer result = copy();
        if (result.bytes != null) result.compact();
        return result;
    }

    public NibbleLayer repeatFirst() {
        if (slices != null) {
            var repeated = new NibbleLayer(slices[0]);
            repeated.explicitZero = slices[0] == 0;
            return repeated;
        }
        if (sparse != null) {
            if (((sparse.zeroMask | sparse.fullMask) & 1) != 0) {
                var repeated = new NibbleLayer((sparse.fullMask & 1) != 0 ? 15 : 0);
                repeated.explicitZero = repeated.fill == 0;
                return repeated;
            }
            byte[] repeated = new byte[BYTE_SIZE];
            // Plane zero is mixed, hence its content is the first packed row.
            for (int i = 0; i < BYTE_SIZE; i += 128)
                System.arraycopy(sparse.data, 0, repeated, i, 128);
            return fromBytes(repeated);
        }
        if (bytes == null) return copy();
        byte[] repeated = new byte[BYTE_SIZE];
        for (int i = 0; i < BYTE_SIZE; i += 128) System.arraycopy(bytes, 0, repeated, i, 128);
        return fromBytes(repeated);
    }
    private void materialize() {
        if (bytes != null) return;
        bytes = toBytes();
        slices = null;
        sparse = null;
    }
    private void compact() {
        // Native even_layer / try_slice_light: scan the 16 planes once.
        // Prefer the existing Java 16-nibble form for fully even planes;
        // otherwise keep native zero/full masks and only the mixed rows.
        int first = bytes[0] & 255, zero = 0, full = 0;
        boolean constant = true, horizontal = true;
        for (int y = 0; y < 16; y++) {
            int start = y << 7, row = bytes[start] & 255;
            boolean same = true;
            for (int i = start + 1; i < start + 128; i++) {
                if ((bytes[i] & 255) != row) { same = false; break; }
            }
            horizontal &= same && row == (row & 15) * 17;
            constant &= same && row == first;
            if (same && row == 0) zero |= 1 << y;
            else if (same && row == 255) full |= 1 << y;
        }
        if (horizontal) {
            if (constant) {
                fill = first & 15;
                explicitZero = fill == 0;
            } else {
                slices = new byte[16];
                for (int y = 0; y < 16; y++) slices[y] = (byte) (bytes[y << 7] & 15);
            }
        } else {
            int skipped = Integer.bitCount(zero | full);
            if (skipped < 2) return; // native mixed > 14: do not compact
            byte[] data = new byte[(16 - skipped) << 7];
            int to = 0;
            for (int y = 0; y < 16; y++) {
                if (((zero | full) & (1 << y)) == 0) {
                    System.arraycopy(bytes, y << 7, data, to, 128);
                    to += 128;
                }
            }
            sparse = new SparseRows(zero, full, data);
        }
        bytes = null;
    }
}
