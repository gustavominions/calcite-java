package calcite.wire;

import java.util.Optional;

/** Local state-only brand lifecycle witness, independent of authentication. */
public final class ClientBrandContractTest {
    public static void main(String[] args)throws Exception{
        var brand=new ClientBrand(Optional.empty(),false);
        require(!brand.seen()&&brand.value().isEmpty());
        brand.accept(payload(""));
        require(brand.seen()&&brand.value().orElseThrow().isEmpty());
        refuses(brand,payload(""));
        refuses(brand,payload("another"));
        var reentered=new ClientBrand(brand.value(),false);
        require(!reentered.seen()&&reentered.value().orElseThrow().isEmpty());
        reentered.accept(payload("other"));require(reentered.seen());
        var inPlay=new ClientBrand(reentered.value(),reentered.seen());
        refuses(inPlay,payload("third"));
        var invalid=new ClientBrand(Optional.empty(),false);
        refuses(invalid,new byte[]{1});require(!invalid.seen());
        invalid.accept(payload("valid"));require(invalid.seen());
        System.out.println("CAL-3047 client brand: fresh/duplicate/empty/reentry/invalid nonmutating local state");
    }
    static byte[] payload(String s){return new PacketWriter().string(s,32767).toByteArray();}
    static void refuses(ClientBrand s,byte[] body)throws Exception{
        try{s.accept(body);throw new AssertionError("brand accepted");}
        catch(ProtocolException expected){}
    }
    static void require(boolean v){if(!v)throw new AssertionError();}
}
