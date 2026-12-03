import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/** Run with Java 11: java tools/OrbProfileReport.java recording.jfr [start-instant] [end-instant]. */
public class OrbProfileReport
{
    public static void main(String[] args) throws Exception
    {
        Instant from = args.length > 1 ? Instant.parse(args[1]) : Instant.MIN;
        Instant until = args.length > 2 ? Instant.parse(args[2]) : Instant.MAX;
        Map<String, Long> threads = new HashMap<>(), self = new HashMap<>(), inclusive = new HashMap<>();
        Map<String, Long> modules = new HashMap<>(), allocations = new HashMap<>();
        Map<Instant, long[]> buckets = new TreeMap<>();
        long samples = 0, clientSamples = 0, gcCount = 0;
        double gcMillis = 0, longestPause = 0;
        Instant first = null, last = null;
        try (RecordingFile recording = new RecordingFile(Path.of(args[0])))
        {
            while (recording.hasMoreEvents())
            {
                RecordedEvent event = recording.readEvent();
                Instant time = event.getStartTime();
                if (time.isBefore(from) || !time.isBefore(until)) continue;
                if (first == null || time.isBefore(first)) first = time;
                if (last == null || time.isAfter(last)) last = time;
                String type = event.getEventType().getName();
                if (type.equals("jdk.GCPhasePause"))
                {
                    double duration = event.getDuration().toNanos() / 1_000_000d;
                    gcMillis += duration;
                    longestPause = Math.max(longestPause, duration);
                    gcCount++;
                }
                if (type.equals("jdk.ObjectAllocationInNewTLAB") || type.equals("jdk.ObjectAllocationOutsideTLAB"))
                {
                    RecordedThread thread = event.getThread();
                    if (thread != null && thread.getJavaName().equals("Client") && event.getStackTrace() != null)
                    {
                        String caller = event.getStackTrace().getFrames().stream().map(OrbProfileReport::method)
                            .filter(name -> name.startsWith("com.orbclickthrough.")).findFirst().orElse(null);
                        if (caller != null) allocations.merge(caller, 1L, Long::sum);
                    }
                }
                if (!type.equals("jdk.ExecutionSample") && !type.equals("jdk.NativeMethodSample")) continue;
                RecordedThread thread = event.getThread("sampledThread");
                String name = thread == null ? "unknown" : thread.getJavaName();
                threads.merge(name, 1L, Long::sum);
                samples++;
                if (!name.equals("Client") || event.getStackTrace() == null || event.getStackTrace().getFrames().isEmpty()) continue;
                clientSamples++;
                long[] bucket = buckets.computeIfAbsent(Instant.ofEpochSecond(time.getEpochSecond() / 10 * 10), key -> new long[3]);
                bucket[0]++;
                self.merge(method(event.getStackTrace().getFrames().get(0)), 1L, Long::sum);
                Set<String> seen = new HashSet<>(), seenModules = new HashSet<>();
                for (RecordedFrame frame : event.getStackTrace().getFrames())
                {
                    String method = method(frame);
                    if (seen.add(method)) inclusive.merge(method, 1L, Long::sum);
                    if (method.startsWith("com.orbclickthrough.")) seenModules.add("Orb Clickthrough");
                    if (method.startsWith("com.interfacelayout.")) seenModules.add("Interface Layouts");
                    if (method.startsWith("com.anchorcustomizer.") || method.contains("AnchorCustomizer")) seenModules.add("Anchor customizer");
                }
                if (seenModules.contains("Orb Clickthrough")) bucket[1]++;
                if (seenModules.contains("Interface Layouts")) bucket[2]++;
                for (String module : seenModules) modules.merge(module, 1L, Long::sum);
            }
        }
        System.out.printf("Window %s to %s%nSamples %d; Client %d; GC pauses %d, total %.2f ms, longest %.2f ms%n",
            first, last, samples, clientSamples, gcCount, gcMillis, longestPause);
        print("Threads", threads, samples, 12);
        print("Client self samples", self, clientSamples, 25);
        print("Client inclusive samples (nested percentages overlap)", inclusive, clientSamples, 35);
        print("Compatibility module inclusive samples", modules, clientSamples, 10);
        print("Orb allocation-trigger samples (not byte totals)", allocations, 0, 15);
        System.out.println("10-second Client buckets: start, samples, Orb Clickthrough stacks, Interface Layouts stacks");
        buckets.forEach((time, counts) -> System.out.printf("%s %6d %6d %6d%n", time, counts[0], counts[1], counts[2]));
    }

    private static String method(RecordedFrame frame)
    {
        return frame.getMethod().getType().getName() + "." + frame.getMethod().getName();
    }

    private static void print(String heading, Map<String, Long> values, long total, int limit)
    {
        System.out.println("\n" + heading);
        values.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(limit)
            .forEach(entry -> System.out.printf("%6d %6.2f%% %s%n", entry.getValue(),
                total == 0 ? 0 : entry.getValue() * 100d / total, entry.getKey()));
    }
}
