package calcite.wire;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** Explicitly configured certificate authorities in PEM SubjectPublicKeyInfo format. */
public final class TrustedChatKeys {
    private TrustedChatKeys() {}
    private static final String BEGIN="-----BEGIN PUBLIC KEY-----", END="-----END PUBLIC KEY-----";

    public static List<PublicKey> load(Path path)throws IOException {
        byte[] data;
        try(var input=Files.newInputStream(path)){data=input.readNBytes(65537);}
        if(data.length>65536)throw new IOException("chat authority file exceeds size limit");
        String text=new String(data,StandardCharsets.US_ASCII).strip();
        var keys=new ArrayList<PublicKey>();
        try {
            var factory=KeyFactory.getInstance("RSA");
            while(!text.isEmpty()){
                if(!text.startsWith(BEGIN)||keys.size()>=16)throw new IOException("expected up to 16 PEM public keys");
                int end=text.indexOf(END,BEGIN.length());
                if(end<0)throw new IOException("unterminated chat authority public key");
                String encoded=text.substring(BEGIN.length(),end).replaceAll("\\s","");
                byte[] der=Base64.getDecoder().decode(encoded);
                PublicKey key=factory.generatePublic(new X509EncodedKeySpec(der));
                if(!(key instanceof RSAPublicKey rsa)||rsa.getModulus().bitLength()<2048)
                    throw new IOException("chat authority must be an RSA public key of at least 2048 bits");
                if(keys.contains(key))throw new IOException("duplicate chat authority public key");
                keys.add(key);
                text=text.substring(end+END.length()).strip();
            }
        }catch(GeneralSecurityException|IllegalArgumentException invalid){
            throw new IOException("invalid chat authority public key",invalid);
        }
        if(keys.isEmpty())throw new IOException("no chat authority public keys configured");
        return List.copyOf(keys);
    }
}
