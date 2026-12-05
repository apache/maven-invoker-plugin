<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Groovy version and extensions

The plugin runs Groovy hook and selector scripts with Groovy 4; the [dependencies report](./dependencies.html) lists
the exact version. Groovy 4.0.33 added the Java 26 and 27
bytecode levels ([GROOVY-12200](https://issues.apache.org/jira/browse/GROOVY-12200)), so scripts also run when Maven
runs on JDK 27. The plugin depends on these Groovy modules:

- `org.apache.groovy:groovy`
- `org.apache.groovy:groovy-json`
- `org.apache.groovy:groovy-nio`, since 3.11.0: `java.nio.file.Path` extension methods such as
  `path.text` and `path.readLines()`
- `org.apache.groovy:groovy-xml`

If your scripts (`setup`, `prebuild`, `postbuild`, `selector`) need another Groovy module, add it as a dependency of
the plugin, with the same version as the Groovy modules above, as the dependencies report lists it, for example:

```xml
<project>
  <build>
    <plugins>
      <plugin>
        <artifactId>maven-invoker-plugin</artifactId>
        <dependencies>
          <dependency>
            <groupId>org.apache.groovy</groupId>
            <artifactId>groovy-yaml</artifactId>
            <version><!-- the Groovy version from the dependencies report --></version>
          </dependency>
        </dependencies>
      </plugin>
    </plugins>
  </build>
</project>
```

Older plugin versions shipped other Groovy versions, so an extension has to match the plugin version you use:

|Plugin version|Groovy|Group ID of the modules|
|:---|:---|:---|
|3.4.0 and later|Groovy 4|`org.apache.groovy`|
|3.3.0|Groovy 3|`org.codehaus.groovy`|
|before 3.3.0|Groovy 2, as `groovy-all`|`org.codehaus.groovy`|
