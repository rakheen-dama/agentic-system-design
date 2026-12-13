---
id: db-connection-pooling
title: Database connection pooling
kind: guide
groups: [engineering]
contextualize: false
---
# Database connection pooling

## Why pools are small

Every Fernway service talks to Postgres through a connection pool. Postgres handles a few hundred connections well and thousands badly, and we run many replicas of each service. A pool of 10 per replica is the default. A bigger pool rarely makes a service faster; it usually makes the database slower for everyone.

## Standard configuration

Services use this pool block in their `application.yaml`. Change the numbers only with a reason written in the pull request.

```yaml
spring:
  datasource:
    hikari:
      maximum-pool-size: 10
      minimum-idle: 2
      connection-timeout: 3000      # ms to wait for a free connection
      idle-timeout: 600000          # close idle connections after 10 min
      max-lifetime: 1500000         # recycle before the proxy's 30 min cut
      leak-detection-threshold: 20000
      validation-timeout: 1000
      pool-name: ${spring.application.name}-pool
      data-source-properties:
        tcpKeepAlive: true
        socketTimeout: 30
        ApplicationName: ${spring.application.name}
        options: "-c statement_timeout=15000 -c lock_timeout=5000"
  replica-datasource:
    url: ${REPLICA_JDBC_URL}
    hikari:
      maximum-pool-size: 6
      minimum-idle: 1
      read-only: true
      connection-timeout: 2000
      pool-name: ${spring.application.name}-replica-pool
management:
  metrics:
    enable:
      hikaricp: true
    tags:
      service: ${spring.application.name}
logging:
  level:
    com.zaxxer.hikari.pool.HikariPool: INFO     # pool stats every 30 s
    com.zaxxer.hikari.pool.ProxyLeakTask: WARN  # leak warnings only
```

## Timeouts that matter

`lock_timeout` stops a query that waits more than five seconds for a row or table lock. Without it a request can hang behind a migration or a long batch job until the client gives up. `statement_timeout` caps any single query at fifteen seconds.

## Symptoms of an exhausted pool

Requests fail with "connection is not available, request timed out after 3000 ms", latency rises in steps, and the pool dashboard shows active connections pinned at the maximum. The cause is almost always slow queries or a lock, not a pool that is too small. Find the slow query before you raise the limit.
