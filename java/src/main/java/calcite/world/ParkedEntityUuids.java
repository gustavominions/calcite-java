package calcite.world;

import calcite.wire.NbtCodec.IntArrayTag;

/** Native generator.place_uuid: a private parked entity placeholder,
 * not the identity allocated by live entity admission. */
final class ParkedEntityUuids {
    private ParkedEntityUuids(){}
    static IntArrayTag at(ChunkPos pos,int index){
        var rng=new WorldgenRandom.Xoroshiro(pos.pack()^((long)index*0x9e3779b97f4a7c15L));
        long most=(rng.nextLong()&~0xf000L)|0x4000L,least=(rng.nextLong()&0x3fffffffffffffffL)|Long.MIN_VALUE;
        return new IntArrayTag(new int[]{(int)(most>>>32),(int)most,(int)(least>>>32),(int)least});
    }
}
