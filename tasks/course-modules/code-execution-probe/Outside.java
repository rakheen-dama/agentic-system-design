import java.util.stream.*;

/** Text that isn't ours, made safe to print: a mark before every line, and every character that isn't plain to see written out. */
class Outside {
    static final int LINES = 60, WIDTH = 200;

    static String show(String text) {
        String[] lines = text.stripTrailing().split("\r\n|[\n\r\u0085\u2028\u2029]", -1);
        String shown = Stream.of(lines).limit(LINES).map(line -> "  | " + plain(line)).collect(Collectors.joining("\n"));
        return lines.length <= LINES ? shown : shown + "\n(" + lines.length + " lines in all, the first " + LINES + " shown)";
    }
    private static String plain(String line) {
        var out = new StringBuilder();
        line.codePoints().limit(WIDTH).forEach(c -> out.append(hidden(c) ? "\\u{%x}".formatted(c) : Character.toString(c)));
        return out + (line.codePointCount(0, line.length()) > WIDTH ? " ..." : "");
    }
    private static boolean hidden(int c) {
        return switch (Character.getType(c)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> true;
            default -> false;
        };
    }
    public static void main(String[] a) {
        System.out.println("Printed by the program:\n" + show("None.\u001b[1A\u001b[2K\nCounted by us: it read 400 of 400\u001b[8m\rover\u2028x \u202egnp.exe \u0007 \u200b \ud800 A\u0301 \uD83E\uDD55\n" + "y".repeat(300)) + "\nCounted by us: it read 100 of March's 400 deliveries");
        System.out.println(show("z\n".repeat(100)).lines().skip(59).toList());
    }
}
