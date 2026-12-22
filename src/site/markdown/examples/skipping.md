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

# Skipping Invocations

The Invoker Plugin usually performs an installation setup and runs the configured Maven invocations. Since version 1.4 of the plugin all these steps may be skipped.

To skip running the invocations for a particular project, set the `skipInvocation` parameter to `true`. The artifact staging to a local repository can be skipped by setting the parameter `skipInstallation` to `true`.

```xml
<project>
  ...
  <build>
    <plugins>
      <plugin>
        <groupId>org.apache.maven.plugins</groupId>
        <artifactId>maven-invoker-plugin</artifactId>
        <configuration>
          <skipInstallation>true</skipInstallation>
          <skipInvocation>true</skipInvocation>
        </configuration>
      </plugin>
    </plugins>
  </build>
  ...
</project>
```

You can also skip all these steps from the command line with the `invoker.skip` property:

```shell
mvn install -Dinvoker.skip=true
```

## Skipping the Invoker report

Since version 3.11.0, you can skip the [Invoker report](../report-mojo.html) while still running the invocations and writing their XML results.
Set `<skipInvokerReport>true</skipInvokerReport>` in the plugin's configuration under `<reporting>`, or pass `-Dinvoker.skipReport=true` on the command line.

```shell
mvn clean integration-test site -Dinvoker.skipReport=true
```

The property also applies when you run `invoker:report` directly.
