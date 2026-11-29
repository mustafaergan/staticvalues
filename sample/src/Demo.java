import java.util.HashMap;
import java.util.Map;

/** Prints a few static strings every two seconds, so changes made from the IDE are visible in the console. */
public class Demo {
    static final String GREETING = "Hello from a constant";
    static String endpoint = "https://api.example.com/v1";
    static final String BUILT = String.valueOf(new StringBuilder("built at runtime"));
    static final Map<String, String> LABELS = new HashMap<>();

    static {
        LABELS.put("title", "Static Values demo");
        LABELS.put("footer", "press Ctrl+C to stop");
    }

    static class NotTouched {
        static String lazy = "initialized only on first use";
    }

    public static void main(String[] args) throws Exception {
        int rounds = args.length > 0 ? Integer.parseInt(args[0]) : Integer.MAX_VALUE;
        long pause = args.length > 1 ? Long.parseLong(args[1]) : 2000;
        for (int i = 0; i < rounds; i++) {
            // Passed as arguments on purpose: "a" + CONSTANT would be folded into one literal by javac.
            System.out.println(String.join(" | ", "GREETING=", GREETING, "endpoint=", endpoint, "BUILT=", BUILT,
                    "title=", LABELS.get("title")));
            Thread.sleep(pause);
        }
    }
}
