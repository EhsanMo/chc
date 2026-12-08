# Third-party sources in the pattern benchmark

The fixtures under this directory are modified copies of third-party source files, kept as test
data for `chc.patterns.benchmark`. They are not part of CHC's own code, are never compiled, and
keep their own licences, not the repository's Apache-2.0 licence. Each modified file says so in its
first line; `case.json` records the exact upstream revision, paths and changes.

| source | revision | cases | licence |
|---|---|---|---|
| Apache Commons Collections | a6094d11c12ea47ae774256f43e82c7d3097899b | adapter-cc-* | Apache-2.0 |
| Apache Commons Lang | d83eabf4ac76fd401d2bf5771e3a6b8a26358857 | bridge-lang-* | Apache-2.0 |
| Google Guava | 14c81e523a4bae39b4329d6476e293867f3169c6 | bridge-guava-splitter | Apache-2.0 |
| Spring Framework (spring-jms) | v6.1.18, 1195bbd50dbdb3e786028aa247aa5d8f7dd5be9f | adapter-spring-* | Apache-2.0 |
| SLF4J | v_2.0.18, 58b66c2c7e840f525c07db4509534ea53ef95b82 | adapter-slf4j-* | MIT |
| OpenJDK | jdk-21+35, 890adb6410dab4606a4f26a942aed02fb2f55387 | adapter-jdk-* | GPL-2.0 WITH Classpath-exception-2.0 |
| Wikipedia, "Adapter pattern" | oldid 1340717395 | adapter-wikipedia-* | CC BY-SA 4.0 |
| Wikipedia, "Bridge pattern" | oldid 1352638337 | bridge-wikipedia-account | CC BY-SA 4.0 |

Changes made to every copied file: Javadoc comments removed and a first-line modification
comment added. Further changes per case are in its `case.json` (`source.trimming`).

## Licence texts

- OpenJDK fixtures (`adapter-jdk-*`): GPL-2.0 with the Classpath Exception, https://openjdk.org/legal/gplv2+ce.html
- Wikipedia fixtures (`adapter-wikipedia-*`, `bridge-wikipedia-*`): CC BY-SA 4.0, https://creativecommons.org/licenses/by-sa/4.0/
  (text from the Wikipedia article revisions in the table above; attribution is to those articles)

## Upstream NOTICE texts (Apache-2.0 §4(d))

Apache Commons Collections
Copyright 2001-2026 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).

Apache Commons Lang
Copyright 2001-2026 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).

Spring Framework (framework-docs/src/docs/dist/notice.txt at the revision above)
Copyright (c) 2002-${copyright} Pivotal, Inc. (placeholder filled at release time)
This product is licensed to you under the Apache License, Version 2.0.

Guava ships no NOTICE file.
