package com.agenticsystemdesign.codeexecution.rival;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.shop.Customer;
import org.junit.jupiter.api.Test;

class QueryToolTest {

    private final QueryTool tool = new QueryTool(Shop.VAN, Shop.BOOK);

    @Test
    void aSecondStatementIsRefusedWhereverItHides() {
        for (String second : new String[] {"SET PASSWORD 'x'", "SET QUERY_TIMEOUT 0", "SELECT 2"}) {
            assertThat(query("SELECT 1; " + second)).isEqualTo("no: only one statement, and no semicolon in it");
            assertThat(query("SELECT 1 -- ;\n" + second)).startsWith("no: ");
        }
        for (String changes : new String[] {"SET PASSWORD 'x'", "SET QUERY_TIMEOUT 0", "CREATE TABLE x AS SELECT 1",
                "SELECT * FROM FINAL TABLE (INSERT INTO customers(id) VALUES ('x'))", "SELECT * FROM csvread('/etc/passwd')"}) {
            assertThat(query(changes)).as(changes).startsWith("no: ");
        }
    }

    @Test
    void aCopyHoldsTheTwoTablesAndNothingOfOurs() {
        assertThat(query("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY 1"))
                .isEqualTo("table_name\ncustomers\ndeliveries\n2 rows");
        assertThat(query("SELECT user_name, is_admin FROM information_schema.users")).isEqualTo("""
                user_name | is_admin
                reader | false
                1 row""");
        assertThat(query("SELECT COUNT(*) AS n, COUNT(minutes_late) AS came FROM deliveries"))
                .isEqualTo("n | came\n400 | 393\n1 row");
    }

    @Test
    void theRowsAreShownAsTheyAre() {
        assertThat(query("SELECT id, id, NULL, 2.50, CAST('NaN' AS FLOAT8), 1.0/3 FROM deliveries WHERE id < 5003;\n"))
                .endsWith("\n5001 | 5001 | - | 2.5 | NaN | 0.33\n5002 | 5002 | - | 2.5 | NaN | 0.33\n2 rows");
        assertThat(query("SELECT id FROM customers WHERE id = 'C-214'")).isEqualTo("None: no row matches.");
        assertThat(query("SELECT id FROM deliveries LIMIT 40")).endsWith("\n40 rows");
        assertThat(query("SELECT id FROM deliveries LIMIT 41")).endsWith("\n41 rows, the first 40 shown");
    }

    /** Each of them reads a customer's text where another type is needed. Some fail before the query runs. */
    @Test
    void noErrorQuotesARow() {
        for (String sql : new String[] {"SELECT CAST(note AS INT) FROM customers", "SELECT CAST(name AS DATE) FROM customers",
                "SELECT CAST((SELECT name FROM customers ORDER BY id LIMIT 1) AS INT)",
                "WITH RECURSIVE x(n) AS (SELECT CAST(name AS INT) FROM customers UNION ALL SELECT n FROM x) SELECT * FROM x",
                "SELECT 'a' ~ (name || '(') FROM customers", "SELECT name LIKE 'a' ESCAPE name FROM customers",
                "SELECT parsedatetime(name, name) FROM customers", "SELECT to_char(since, name) FROM customers",
                "SELECT CAST(name AS ENUM('a')) FROM customers", "SELECT hash(name, name) FROM customers",
                "SELECT signal('45000', name) FROM customers", "SELECT name::uuid FROM customers"}) {
            assertThat(query(sql)).as(sql).startsWith("no: ")
                    .doesNotContain(Shop.BOOK.all().stream().map(Customer::name).toList());
        }
        assertThat(query("SELECT nme FROM customers")).isEqualTo("no: Column \"nme\" not found");
        assertThat(query("SELECT week, id FROM deliveries GROUP BY id")).isNotEqualTo("no: it stopped while it ran");
        assertThat(query("SELECT week, COUNT(*) FROM deliveries GROUP BY round"))
                .isEqualTo("no: Column \"week\" must be in the GROUP BY list");
    }

    private String query(String sql) {
        try {
            return tool.query(sql);
        } catch (QueryTool.NoRows e) {
            return "no: " + e.getMessage();
        }
    }
}
