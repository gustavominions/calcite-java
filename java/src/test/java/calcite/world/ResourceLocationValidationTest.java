package calcite.world;

import java.util.Random;

/** Compare the allocation-free validation path with the original regex rules. */
public final class ResourceLocationValidationTest {
    private static String original(String string) {
        int p=string.indexOf(':');
        String namespace=p<=0?"minecraft":string.substring(0,p);
        String value=p<0?string:string.substring(p+1);
        if(namespace.equals("..")||!namespace.matches("[a-z0-9_.-]*")||!value.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException("invalid resource location "+string);
        return namespace+":"+value;
    }

    private static void check(String input) {
        String expected;
        try { expected=original(input); }
        catch(IllegalArgumentException invalid) {
            try { ClimateRouter.qualified(input); }
            catch(IllegalArgumentException correct) {
                if(!invalid.getMessage().equals(correct.getMessage())) throw new AssertionError(input);
                return;
            }
            throw new AssertionError("accepted "+input);
        }
        if(!expected.equals(ClimateRouter.qualified(input))) throw new AssertionError(input);
    }

    public static void main(String[] args) {
        for(String s:new String[]{"",":","..:x","minecraft:","a:b:c","a/b",":a","minecraft:stone"})
            check(s);
        var r=new Random(42);
        String alphabet="az09_./-:AZ !é\u0000";
        for(int i=0;i<100000;i++) {
            var s=new StringBuilder();
            for(int n=r.nextInt(20);n>0;n--) s.append(alphabet.charAt(r.nextInt(alphabet.length())));
            check(s.toString());
        }
        System.out.println("ResourceLocationValidationTest passed");
    }
}
