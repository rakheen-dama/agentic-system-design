import java.nio.charset.StandardCharsets; import java.sql.*; import java.util.*;

/** The rival's tool for the probe: one SELECT over the rows in H2, as a user who may only read. One base64 line in, one out. */
class H2Query {
    static final String URL = "jdbc:h2:mem:copy;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=DAY,VALUE";
    static final int SHOWN = 40, COUNTED = 10_000;

    public static void main(String[] args) throws Exception {
        var owner = DriverManager.getConnection(URL + ";DB_CLOSE_DELAY=-1", "owner", "o");
        try (var s = owner.createStatement()) {
            for (String sql : java.nio.file.Files.readString(java.nio.file.Path.of(args[0])).split(";\n")) if (!sql.isBlank()) s.execute(sql);
            s.execute("create user reader password 'r'"); s.execute("grant select on deliveries, customers to reader");
        }
        var in = new Scanner(System.in);
        while (in.hasNextLine()) {
            String sql = new String(Base64.getDecoder().decode(in.nextLine()), StandardCharsets.UTF_8), answer;
            try (var c = DriverManager.getConnection(URL, "reader", "r"); var s = c.createStatement()) {
                s.setQueryTimeout(3);
                try (var rows = s.executeQuery(sql)) { answer = "ok\n" + text(rows); }
            } catch (SQLException e) { answer = "error\n" + ((org.h2.jdbc.JdbcException) e).getOriginalMessage(); }
            System.out.println(Base64.getEncoder().encodeToString(answer.getBytes(StandardCharsets.UTF_8))); System.out.flush();
        }
    }
    static String text(ResultSet rows) throws SQLException {
        var meta = rows.getMetaData(); var out = new StringBuilder(); int n = 0, width = meta.getColumnCount();
        for (int i = 1; i <= width; i++) out.append(i > 1 ? " | " : "").append(meta.getColumnLabel(i));
        while (n < COUNTED && rows.next()) if (++n <= SHOWN) for (int i = 1; i <= width; i++) out.append(i > 1 ? " | " : "\n").append(cell(rows.getObject(i)));
        return n == 0 ? "None: no row matches." : out + "\n" + n + (n == 1 ? " row" : " rows") + (n > SHOWN ? ", the first 40 shown" : "");
    }
    static String cell(Object v) {
        if (v == null) return "-";
        if (v instanceof Double || v instanceof java.math.BigDecimal) return new java.math.BigDecimal(v.toString()).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return v.toString();
    }
}
