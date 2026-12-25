package calcite.config;

import java.nio.charset.StandardCharsets;
import java.util.List;

public final class GpuWorldgenSettingsTest {
    public static void main(String[] args) {
        var off=GpuWorldgenSettings.Mode.OFF;
        var pregen=GpuWorldgenSettings.Mode.PREGEN;
        var always=GpuWorldgenSettings.Mode.ALWAYS;
        check("",off,"");
        for(String value:List.of("off","","ALWAYS","Pregen","true","always ","unexpected","0"))
            check("gpu-worldgen="+value+"\n",off,"");
        check("gpu-worldgen=pregen\n",pregen,"");
        check("gpu-worldgen=always\ngpu-worldgen-device=RTX 4090\n",always,"RTX 4090");
        check("gpu-worldgen=off\ngpu-worldgen-device=AMD\n",off,"AMD");
        check("gpu-worldgen=pregen\ngpu-worldgen=always\ngpu-worldgen-device=nvidia\n",always,"nvidia");
        check("gpu-worldgen: pregen\ngpu-worldgen-device=\u00e5\n",pregen,"å");
        check("gpu-worldgen=pre\\\n gen\ngpu-worldgen-device=\n",pregen,"");
        System.out.println("15 GPU property rows: native mode defaults/invalid, device and requested pregen/always, explicit CPU-only fallback");
    }
    private static void check(String raw,GpuWorldgenSettings.Mode mode,String device) {
        var s=GpuWorldgenSettings.load(OrderedProperties.decode(raw.getBytes(StandardCharsets.UTF_8)).properties());
        if(s.mode()!=mode||!s.device().equals(device))throw new AssertionError(raw+" -> "+s);
        boolean expectedLive=mode==GpuWorldgenSettings.Mode.ALWAYS,expectedPregen=mode!=GpuWorldgenSettings.Mode.OFF;
        if(s.requestsCard(false)!=expectedLive||s.requestsCard(true)!=expectedPregen)throw new AssertionError("requested mode");
        var notice=s.cpuFallbackNotice();
        if(notice.isPresent()!=expectedPregen||notice.isPresent()&&!notice.get().contains("Chunks are generated on the CPU."))
            throw new AssertionError("CPU fallback notice");
    }
}
