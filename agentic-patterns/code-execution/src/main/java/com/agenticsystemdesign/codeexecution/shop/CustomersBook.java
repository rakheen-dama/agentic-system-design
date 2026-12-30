package com.agenticsystemdesign.codeexecution.shop;

import java.time.LocalDate;
import java.util.List;

/** Ines's own book: who the customers are. The van company has never seen it. */
public final class CustomersBook {

    private final List<Customer> customers;

    public CustomersBook(String resource) {
        customers = CsvFile.read(resource, 6,
                row -> new Customer(row[0], row[1], row[2], row[3], LocalDate.parse(row[4]), row[5]));
    }

    public Customer find(String id) {
        return customers.stream().filter(customer -> customer.id().equals(id)).findFirst()
                .orElseThrow(() -> new Refusal("there is no customer with this id"));
    }

    public List<Customer> all() {
        return customers;
    }
}
