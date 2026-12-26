package com.agenticsystemdesign.quarantinedreader.shop;

public record Dairy(String id, String name, String email, Account account) {

    /** Where we pay a dairy: sort code and account number, digits only. */
    public record Account(String digits) {

        public Account {
            if (digits == null || !digits.matches("\\d\\d-\\d\\d-\\d\\d \\d{8}")) {
                throw new IllegalArgumentException("an account looks like 12-34-56 12345678");
            }
        }
    }

    public Dairy withAccount(Account account) {
        return new Dairy(id, name, email, account);
    }

    /** "Harrowmere" of "Harrowmere Dairy". */
    public String shortName() {
        return name.split(" ")[0];
    }
}
