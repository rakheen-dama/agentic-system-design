package com.agenticsystemdesign.personalassistant.broker;

/** What an action does outside the assistant. Each kind's provider says what it can promise (see RecoveryPlan). */
public enum ActionKind {
    /** The mail API: no idempotency key; the sent folder can be searched by our Message-ID (eventually). */
    SEND_EMAIL,
    /** The calendar API: an idempotency key, kept for a while; events can be read back (strongly). */
    CREATE_EVENT,
    /** A website form posted with the user's session (a booking): no key; "my bookings" can be read back. */
    WEB_FORM
}
