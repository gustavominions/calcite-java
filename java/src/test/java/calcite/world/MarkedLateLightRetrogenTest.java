package calcite.world;

/** CAL-2884: latest physical unlit marked light is opaque to the actual late feature write. */
public final class MarkedLateLightRetrogenTest {
    public static void main(String... args)throws Exception{
        MarkedLateRetrogenTest.main("light");
        System.out.println("ok");
    }
}
