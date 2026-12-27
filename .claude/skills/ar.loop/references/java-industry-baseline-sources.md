# Java coding rules — industry research (2026-12-02, trimmed 2026-12-12)

Source research for the "industry baseline" sections of this repository's code rulebook. Sources
that do not apply to this stack (Android, archived style guides) were removed when the package
was ported; section 6 lists the framework references for the stack in `references/stack.md`.

## 1. Sources

| #   | Source                                                          | Author           | Focus                                                                       | Link                                                                                       | Tooling                                            |
| --- | --------------------------------------------------------------- | ---------------- | --------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------ | -------------------------------------------------- |
| 1   | Google Java Style Guide                                         | Google           | Formatting, naming, Javadoc                                                 | https://google.github.io/styleguide/javaguide.html                                         | google-java-format, Checkstyle `google_checks.xml` |
| 2   | Java Style Guidelines (draft, v6)                               | OpenJDK          | Code style of the JDK itself                                                | https://cr.openjdk.org/~alundblad/styleguide/index-v6.html                                 | Checkstyle (openjdk)                               |
| 3   | Alibaba Java Coding Guidelines (P3C, "Huangshan" edition, 2022) | Alibaba          | Correctness, concurrency, databases, security; Mandatory/Recommended levels | https://github.com/alibaba/p3c                                                             | P3C PMD rules, IntelliJ plugin                     |
| 4   | SEI CERT Oracle Coding Standard for Java                        | CMU SEI + Oracle | Security and reliability (about 160 rules)                                  | https://cmu-sei.github.io/secure-coding-standards/sei-cert-oracle-coding-standard-for-java | SpotBugs + FindSecBugs, Sonar                      |
| 5   | _Effective Java_, 3rd edition                                   | Joshua Bloch     | API design and idioms (90 items)                                            | book (Addison-Wesley, 2018)                                                                | Error Prone, Sonar                                 |
| 6   | _Clean Code_                                                    | Robert C. Martin | Readability                                                                 | book                                                                                       | –                                                  |

## 2. Formatting comparison

| Rule               | Google                                                   | OpenJDK                                                  |
| ------------------ | -------------------------------------------------------- | -------------------------------------------------------- |
| Indent             | 2 spaces (§4.2)                                          | 4 spaces, no tabs                                        |
| Continuation       | at least +4 (§4.5.2)                                     | +8 or aligned                                            |
| Max line length    | 100 (§4.4)                                               | "generally" 80, "rarely if ever" over 100                |
| Wildcard imports   | forbidden, static ones too (§3.3.1)                      | generally not; at most one per file                      |
| Braces always      | yes, even for an empty or single-statement body (§4.1.1) | recommended; required when the block spans several lines |
| Field prefixes     | none                                                     | none                                                     |
| `@Override` always | yes, except for a `@Deprecated` parent (§6.1)            | "wherever possible"                                      |

**Conclusion:** there is no single format. Pick one convention and enforce it with a formatter in the build (google-java-format or Spotless) rather than in reviews. This repository uses google-java-format through Spotless (`references/stack.md`).

## 3. Rules most sources share

### Naming

- `UpperCamelCase` for classes, `lowerCamelCase` for methods and fields, `UPPER_SNAKE_CASE` for `static final` constants, lowercase packages.
- Acronyms are written as words: `XmlHttpRequest`, `customerId` (Google, Alibaba).
- No Hungarian notation.
- No magic values: extract them into named constants (Alibaba, mandatory).

### Structure

- One top-level class per file; overloads stay together (Google).
- Every `switch` is exhaustive; for Google this may mean an empty `default` (§4.8.4.3). Alibaba always requires `default`. Fall-through is commented.
- Modifiers in JLS order: `public protected private abstract default static final ...`.
- `long` literals use an uppercase `L` (`10L`), because `l` looks like `1` (Google §4.8.8).

### Exceptions

- A caught exception is never ignored; a deliberate ignore explains why in a comment (Google, CERT ERR00-J).
- Don't use exceptions for ordinary control flow (Effective Java item 69; Alibaba).
- No `return` in `finally` (Alibaba, CERT ERR04-J).
- Use try-with-resources for resources (Effective Java item 9; CERT FIO04-J).
- Don't use `finalize()` (Google, Effective Java item 8).

### Objects and APIs (Effective Java)

- Static factories instead of constructors; a builder for many parameters (items 1–2).
- Override `hashCode` whenever you override `equals` (items 10–11; Alibaba: mandatory).
- Minimize accessibility and mutability (items 15–17).
- Favor composition over inheritance (item 18).
- Prefer interfaces to abstract classes; refer to objects by their interfaces (items 20 and 64).
- No raw generic types (item 26); enums instead of `int` constants (item 34).
- Return empty collections, not `null` (item 54). Use `Optional` judiciously, for return values only (item 55).
- Check parameters at the start of a method (item 49).

### Collections and values (Alibaba P3C)

- Don't remove elements from a collection inside `foreach`; use `Iterator.remove` or `removeIf`.
- Put the constant on the left: `"x".equals(s)` or `Objects.equals`.
- Compare wrapper types (`Integer`) with `equals`, not `==`.
- Compare `BigDecimal` with `compareTo`, not `equals`, and never create it with `new BigDecimal(double)`. _From memory of the full Alibaba handbook: not in the PMD rule list._
- POJO fields use wrapper types, not primitives.
- `Arrays.asList` and `subList` are views, not independent collections; be careful when modifying them.
- Size a collection at creation when possible (Collection 6, Recommended).

### Concurrency (Alibaba, CERT LCK/THI/VNA, _Java Concurrency in Practice_)

- Create thread pools with `ThreadPoolExecutor`, not `Executors.newFixedThreadPool` and similar: their unbounded queues lead to OOM (Alibaba, mandatory).
- Give threads and pools meaningful names.
- `SimpleDateFormat` is not thread-safe and is never held in a `static` field (Alibaba Concurrency 5); prefer `java.time` and `DateTimeFormatter`.
- Clean up `ThreadLocal` with `remove()` in `finally`.
- Lock with minimal scope and in a consistent order to avoid deadlocks.
- Never call `Thread.run()` directly (CERT THI00-J).

### Security (SEI CERT)

Rule categories: IDS, DCL, EXP, NUM, STR, OBJ, MET, ERR, VNA, LCK, THI, TPS, TSM, FIO, SER, SEC, ENV, JNI, MSC, DRD.

- ERR00-J: do not suppress or ignore checked exceptions.
- ERR04-J: do not complete abruptly from a `finally` block.
- FIO04-J: release resources when they are no longer needed.
- THI00-J: do not invoke `Thread.run()`.
- IDS00-J: prevent SQL injection with `PreparedStatement`.
- IDS: validate and normalize input; no unsanitized data in logs (IDS03-J).
- MSC03-J: never hard-code sensitive information.
- SER12-J: prevent deserialization of untrusted data.
- FIO: close resources and guard file paths (path traversal).
- OBJ06-J: defensively copy mutable inputs and mutable internal components (also Effective Java item 50).
- Keep sensitive data out of exceptions and `toString`.

### Logging and comments

- Log through a facade (SLF4J) with placeholders (`log.info("x={}", x)`), not concatenation (Alibaba).
- Javadoc on every public API; the first sentence is a summary (Google, OpenJDK).
- Comments explain why, not what (Clean Code).
- No commented-out code (Alibaba, Clean Code).

## 4. Enforcement recommendations

1. **Style baseline:** Google Java Style with google-java-format, or OpenJDK style with 4 spaces, enforced by Spotless in Gradle and checked by the local gate.
2. **Correctness:** Error Prone and SpotBugs.
3. **Security:** FindSecBugs and Sonar, mapped to CERT rules.
4. **Practices:** Alibaba's P3C PMD rules give the most concrete list of mandatory rules.
5. **Design:** Effective Java and Clean Code in reviews; these cannot be automated.

## 5. Verification against the sources (2026-12-02)

| Source                     | Checked against                                                                     | Result                                                                                                                                      |
| -------------------------- | ----------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------- |
| Google                     | javaguide.html, read in full                                                        | all rules confirmed, with section numbers                                                                                                   |
| OpenJDK                    | style guide v6 (draft, 2015)                                                        | confirmed; the import and brace rules are softer than first recorded                                                                        |
| Alibaba P3C                | p3c and p3c-pmd READMEs ("Huangshan", 2022-02-03; Mandatory and Recommended levels) | 11 of 13 rules confirmed. The BigDecimal rule is absent from the PMD rule list; for HashMap there is only the general collection-size rule. |
| SEI CERT                   | the rules index                                                                     | titles of all 9 cited rules confirmed                                                                                                       |
| Effective Java, Clean Code | –                                                                                   | from memory: books, not re-checked                                                                                                          |

## 6. Stack framework references (added 2026-12-12)

Official documentation for the frameworks in `references/stack.md`. Listed as starting points; their
content was not re-verified when this list was added.

| Topic             | Source                  | Link                                                         |
| ----------------- | ----------------------- | ------------------------------------------------------------ |
| Spring Boot       | Spring Boot reference   | https://docs.spring.io/spring-boot/reference/                |
| Micronaut         | Micronaut guide         | https://docs.micronaut.io/latest/guide/                      |
| Testcontainers    | Testcontainers for Java | https://java.testcontainers.org/                             |
| JUnit 5           | JUnit user guide        | https://junit.org/junit5/docs/current/user-guide/            |
| Gradle toolchains | Gradle user manual      | https://docs.gradle.org/current/userguide/toolchains.html    |
| Spotless          | Spotless Gradle plugin  | https://github.com/diffplug/spotless/tree/main/plugin-gradle |
| React             | Rules of React          | https://react.dev/reference/rules                            |
| Vitest            | Vitest guide            | https://vitest.dev/guide/                                    |
| Testing Library   | Guiding principles      | https://testing-library.com/docs/guiding-principles          |
