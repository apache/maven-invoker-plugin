/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 * 
 *   http://www.apache.org/licenses/LICENSE-2.0
 * 
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

def FS = File.separator
def buildLogOfProject1 = new File(basedir, 'target/it/project/build.log.1').text.normalize()
def buildLogOfProject = new File(basedir, 'target/it/project/build.log').text.normalize()

def buildLog = new File(basedir, 'build.log').text.normalize()

assert buildLog.contains('*** begin build.log for: project' + FS + 'pom.xml ***')
assert buildLog.contains('*** build.log for execution: 1 ***')
assert buildLog.contains(buildLogOfProject1)
assert buildLog.contains('*** build.log for execution: 2 ***')
assert buildLog.contains(buildLogOfProject)
assert buildLog.contains('*** end build.log for: project' + FS + 'pom.xml ***')

// the build was re-run so the error must be present in each execution log
def fatalModelVersionMessage = "[FATAL] 'modelVersion' of '99.0.0'"
assert buildLogOfProject1.contains(fatalModelVersionMessage)
assert buildLogOfProject.contains(fatalModelVersionMessage)

assert buildLog.contains('ERROR] Failed to execute goal org.apache.maven.plugins:maven-invoker-plugin:' + projectVersion + ':run')
