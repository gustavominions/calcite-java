package calcite.world;

/** CAL-2884: latest saved light wins as a whole, or prior initial light is retained. */
public final class MarkedLateLightFallbackTest {
    public static void main(String... args)throws Exception{
        for(String mode:new String[]{"direct","replace","fallback"})MarkedLateRetrogenTest.main(mode);
        System.out.println("ok");
    }
}
