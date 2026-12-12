/**
 * The frozen contracts every work package builds against: workflow and activity payloads, the workflow and
 * activity interfaces, and the ports (model, sandbox, code host, trace).
 *
 * <p>Every payload crosses Temporal's default data converter, which is <b>Jackson 2</b> ({@code com.fasterxml}),
 * not Boot's Jackson 3. So payloads are records of strings, numbers, booleans, enums, lists, sets and maps of those,
 * and other payload records: no {@code tools.jackson} types, no {@code Duration} or {@code Instant} (times are
 * seconds or epoch millis), no {@code Path}. Tool arguments travel as JSON <i>strings</i>, parsed by the tool.
 * {@code HarnessPayloadsHardeningTest} round-trips every payload through the converter.
 */
package com.agenticsystemdesign.agentsandharnesses.contracts;
