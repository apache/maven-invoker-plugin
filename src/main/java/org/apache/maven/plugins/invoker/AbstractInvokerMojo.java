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
package org.apache.maven.plugins.invoker;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.MessageFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Model;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.invoker.model.BuildJob;
import org.apache.maven.plugins.invoker.model.io.xpp3.BuildJobXpp3Writer;
import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Mirror;
import org.apache.maven.settings.Profile;
import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.SettingsUtils;
import org.apache.maven.settings.TrackableBase;
import org.apache.maven.settings.building.DefaultSettingsBuildingRequest;
import org.apache.maven.settings.building.SettingsBuilder;
import org.apache.maven.settings.building.SettingsBuildingException;
import org.apache.maven.settings.building.SettingsBuildingRequest;
import org.apache.maven.settings.io.xpp3.SettingsXpp3Writer;
import org.apache.maven.shared.invoker.CommandLineConfigurationException;
import org.apache.maven.shared.invoker.DefaultInvocationRequest;
import org.apache.maven.shared.invoker.InvocationRequest;
import org.apache.maven.shared.invoker.InvocationResult;
import org.apache.maven.shared.invoker.Invoker;
import org.apache.maven.shared.invoker.MavenCommandLineBuilder;
import org.apache.maven.shared.invoker.MavenInvocationException;
import org.apache.maven.shared.scriptinterpreter.ScriptException;
import org.apache.maven.shared.scriptinterpreter.ScriptReturnException;
import org.apache.maven.shared.scriptinterpreter.ScriptRunner;
import org.apache.maven.toolchain.ToolchainManager;
import org.codehaus.plexus.interpolation.InterpolationException;
import org.codehaus.plexus.interpolation.Interpolator;
import org.codehaus.plexus.interpolation.MapBasedValueSource;
import org.codehaus.plexus.interpolation.RegexBasedInterpolator;
import org.codehaus.plexus.util.DirectoryScanner;
import org.codehaus.plexus.util.FileUtils;
import org.codehaus.plexus.util.IOUtil;
import org.codehaus.plexus.util.InterpolationFilterReader;
import org.codehaus.plexus.util.NioFiles;
import org.codehaus.plexus.util.ReflectionUtils;
import org.codehaus.plexus.util.cli.CommandLineException;
import org.codehaus.plexus.util.cli.CommandLineUtils;
import org.codehaus.plexus.util.cli.Commandline;
import org.codehaus.plexus.util.cli.StreamConsumer;
import org.codehaus.plexus.util.xml.XmlStreamReader;
import org.codehaus.plexus.util.xml.XmlStreamWriter;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.codehaus.plexus.util.xml.Xpp3DomWriter;

import static org.apache.maven.shared.utils.logging.MessageUtils.buffer;

/**
 * Provides common code for mojos invoking sub builds.
 *
 * @author Stephen Connolly
 * @since 15-Aug-2009 09:09:29
 */
public abstract class AbstractInvokerMojo extends AbstractMojo {
    private static final float ONE_SECOND = 1000.0F;

    /**
     * The name of the user property used to select projects to run.
     */
    private static final String INVOKER_TEST_PROPERTY = "invoker.test";

    /**
     * Resolver configuration property enabling the split local repository layout, see the protected
     * <code>org.eclipse.aether.internal.impl.LocalPathPrefixComposerFactorySupport.CONF_PROP_SPLIT</code>.
     */
    static final String SPLIT_LOCAL_REPOSITORY_PROPERTY = "aether.enhancedLocalRepository.split";

    /**
     * The script variable names that are set for each script run and win over the {@link #scriptVariables}.
     */
    private static final Set<String> PER_RUN_SCRIPT_VARIABLES = Collections.unmodifiableSet(
            new TreeSet<>(Arrays.asList("basedir", "scriptdir", "context", "buildLog", "job")));

    /**
     * Flag used to suppress certain invocations. This is useful in tailoring the build using profiles.
     *
     * @since 1.1
     */
    @Parameter(property = "invoker.skip", defaultValue = "false")
    private boolean skipInvocation;

    /**
     * Flag used to suppress the summary output notifying of successes and failures. If set to <code>true</code>, the
     * only indication of the build's success or failure will be the effect it has on the main build (if it fails, the
     * main build should fail as well). If {@link #streamLogs} is enabled, the sub-build summary will also provide an
     * indication.
     *
     * @since 1.0
     */
    @Parameter(defaultValue = "false")
    protected boolean suppressSummaries;

    /**
     * Flag used to determine whether the build logs should be output to the normal mojo log.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.streamLogs", defaultValue = "false")
    private boolean streamLogs;

    /**
     * The local repository for caching artifacts. It is strongly recommended to specify a path to an isolated
     * repository like <code>${project.build.directory}/it-repo</code>. Otherwise, your ordinary local repository will
     * be used, potentially soiling it with broken artifacts.
     * <p>
     * The forked builds always read this repository in the flat layout that <code>invoker:install</code> writes:
     * the plugin passes <code>-Daether.enhancedLocalRepository.split=false</code> to every forked build, which
     * outranks a split local repository enabled through the merged user settings or the settings file. An IT that
     * needs the split layout can set that property through {@link #properties} or its user properties file.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.localRepositoryPath", defaultValue = "${settings.localRepository}")
    private File localRepositoryPath;

    /**
     * Directory to search for integration tests.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.projectsDirectory", defaultValue = "${basedir}/src/it/")
    private File projectsDirectory;

    /**
     * Base directory where all build reports are written to. Every execution of an integration test will produce an XML
     * file which contains the information about success or failure of that particular build job. The format of the
     * resulting XML file is documented in the given <a href="./build-job.html">build-job</a> reference.
     *
     * @since 1.4
     */
    @Parameter(property = "invoker.reportsDirectory", defaultValue = "${project.build.directory}/invoker-reports")
    private File reportsDirectory;

    /**
     * A flag to disable the generation of build reports.
     *
     * @since 1.4
     */
    @Parameter(property = "invoker.disableReports", defaultValue = "false")
    private boolean disableReports;

    /**
     * <p>Directory to which projects should be cloned prior to execution. If not set or set to special value {@code none},
     * each integration test will be run in the directory in which the corresponding IT POM was found. In this case, you most likely want to
     * configure your SCM to ignore <code>target</code> and <code>build.log</code> in the test's base directory.
     *
     * <p><b>Exception</b>: when a project using invoker plugin is of <i>maven-plugin</i> packaging:
     * In such a case IT projects will be cloned to and executed in <code>target/its</code> by default.
     *
     * <p><b>Note</b>: cloning needs to be enabled for properties filtering to work.
     *
     * @since 1.1
     */
    @Parameter(property = "invoker.cloneProjectsTo")
    private File cloneProjectsTo;

    // CHECKSTYLE_OFF: LineLength
    /**
     * Some files are normally excluded when copying the IT projects from the directory specified by the parameter
     * projectsDirectory to the directory given by cloneProjectsTo (e.g. <code>.svn</code>, <code>CVS</code>,
     * <code>*~</code>, etc: see <a href=
     * "https://codehaus-plexus.github.io/plexus-utils/apidocs/org/codehaus/plexus/util/AbstractScanner.html#DEFAULTEXCLUDES">
     * reference</a> for full list). Setting this parameter to <code>true</code> will cause all files to be copied to
     * the <code>cloneProjectsTo</code> directory.
     *
     * @since 1.2
     */
    @Parameter(defaultValue = "false")
    private boolean cloneAllFiles;
    // CHECKSTYLE_ON: LineLength

    /**
     * Ensure the {@link #cloneProjectsTo} directory is not polluted with files from earlier invoker runs.
     *
     * @since 1.6
     */
    @Parameter(defaultValue = "true")
    private boolean cloneClean;

    /**
     * A single POM to build, skipping any scanning parameters and behavior.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.pom")
    private File pom;

    /**
     * Include patterns for searching the integration test directory for projects. This parameter is meant to be set
     * from the POM. If this parameter is not set, the plugin will search for all <code>pom.xml</code> files one
     * directory below {@link #projectsDirectory} (i.e. <code>*&#47;pom.xml</code>).<br>
     * <br>
     * Starting with version 1.3, mere directories can also be matched by these patterns. For example, the include
     * pattern <code>*</code> will run Maven builds on all immediate sub directories of {@link #projectsDirectory},
     * regardless if they contain a <code>pom.xml</code>. This allows to perform builds that need/should not depend on
     * the existence of a POM.
     *
     * @since 1.0
     */
    @Parameter
    private List<String> pomIncludes = Collections.singletonList("*/pom.xml");

    /**
     * Exclude patterns for searching the integration test directory. This parameter is meant to be set from the POM. By
     * default, no POM files are excluded. For the convenience of using an include pattern like <code>*</code>, the
     * custom settings file specified by the parameter {@link #settingsFile} will always be excluded automatically.
     *
     * @since 1.0
     */
    @Parameter
    private List<String> pomExcludes = Collections.emptyList();

    /**
     * Include patterns for searching the projects directory for projects that need to be run before the other projects.
     * This parameter allows to declare projects that perform setup tasks like installing utility artifacts into the
     * local repository. Projects matched by these patterns are implicitly excluded from the scan for ordinary projects.
     * Also, the exclusions defined by the parameter {@link #pomExcludes} apply to the setup projects, too. Default
     * value is: <code>setup*&#47;pom.xml</code>.
     *
     * @since 1.3
     */
    @Parameter
    private List<String> setupIncludes = Collections.singletonList("setup*/pom.xml");

    /**
     * The list of goals to execute on each project. Default value is: <code>package</code>.
     *
     * @since 1.0
     */
    @Parameter
    private List<String> goals = Collections.singletonList("package");

    /**
     * Relative path of a selector script to run prior in order to decide if the build should be executed. This script
     * may be written with either BeanShell or Groovy. If the file extension is omitted (e.g. <code>selector</code>),
     * the plugin searches for the file by trying out the well-known extensions <code>.bsh</code> and
     * <code>.groovy</code>. BeanShell scripts are deprecated and will stop being supported; write new scripts in
     * Groovy and port existing <code>.bsh</code> scripts. If this script exists for a particular project but returns any non-null value different
     * from <code>true</code>, the corresponding build is flagged as skipped. In this case, none of the pre-build hook
     * script, Maven nor the post-build hook script will be invoked. If this script throws an exception, the
     * corresponding build is flagged as in error, and none of the pre-build hook script, Maven not the post-build hook
     * script will be invoked.
     *
     * @since 1.5
     */
    @Parameter(property = "invoker.selectorScript", defaultValue = "selector")
    private String selectorScript;

    /**
     * Relative path of a pre-build hook script to run prior to executing the build. This script may be written with
     * either BeanShell or Groovy (since 1.3). If the file extension is omitted (e.g. <code>prebuild</code>), the plugin
     * searches for the file by trying out the well-known extensions <code>.bsh</code> and <code>.groovy</code>.
     * BeanShell scripts are deprecated and will stop being supported; write new scripts in Groovy and port existing
     * <code>.bsh</code> scripts. If this
     * script exists for a particular project but returns any non-null value different from <code>true</code> or throws
     * an exception, the corresponding build is flagged as a failure. In this case, Maven will not be invoked, but the
     * post-build hook script still runs.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.preBuildHookScript", defaultValue = "prebuild")
    private String preBuildHookScript;

    /**
     * Relative path of a cleanup/verification hook script to run after executing the build. This script may be written
     * with either BeanShell or Groovy (since 1.3). If the file extension is omitted (e.g. <code>verify</code>), the
     * plugin searches for the file by trying out the well-known extensions <code>.bsh</code> and <code>.groovy</code>.
     * BeanShell scripts are deprecated and will stop being supported; write new scripts in Groovy and port existing
     * <code>.bsh</code> scripts. If this script exists for a particular project but returns any non-null value different from <code>true</code> or
     * throws an exception, the corresponding build is flagged as a failure.
     * <p>
     * The script runs once the project has been built, also when the build or the pre-build hook script has failed, so
     * it can clean up. In that case the first failure stays the result of the build and a failure of this script is only
     * attached to it and written to the <code>build.log</code>, if there is one. If the project is invoked several times
     * (for example with <code>invoker.goals.2</code>), the script <code>postbuild.N</code> (for example
     * <code>postbuild.1.groovy</code>) runs only after invocation N succeeded, whereas this script runs at the end
     * of the job whatever happened before.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.postBuildHookScript", defaultValue = "postbuild")
    private String postBuildHookScript;

    /**
     * Whether running a BeanShell script logs the deprecation warning. Set it to <code>false</code> to silence the
     * warning for a while, until the scripts are ported to Groovy.
     *
     * @since 3.11.0
     */
    @Parameter(property = "invoker.beanShellWarning", defaultValue = "true")
    private boolean beanShellWarning;

    /**
     * Location of a properties file that defines CLI properties for the test.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.testPropertiesFile", defaultValue = "test.properties")
    private String testPropertiesFile;

    /**
     * Common set of properties to pass in on each project's command line, via -D parameters.
     *
     * @since 1.1
     */
    @Parameter
    private Map<String, String> properties;

    /**
     * Whether to show errors in the build output.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.showErrors", defaultValue = "false")
    private boolean showErrors;

    /**
     * Whether to show debug statements in the build output.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.debug", defaultValue = "false")
    private boolean debug;

    /**
     * Whether to execute Maven in quiet mode.
     *
     * @since 3.3.0
     */
    @Parameter(property = "invoker.quiet", defaultValue = "false")
    private boolean quiet;

    /**
     * Suppress logging to the <code>build.log</code> file.
     *
     * @since 1.0
     */
    @Parameter(property = "invoker.noLog", defaultValue = "false")
    private boolean noLog;

    /**
     * By default a {@code build.log} is created in the root of the project. By setting this folder
     * files are written to a different folder, respecting the structure of the projectsDirectory.
     *
     * @since 3.2.0
     */
    @Parameter
    private File logDirectory;

    /**
     * List of profile identifiers to explicitly trigger in the build.
     *
     * @since 1.1
     */
    @Parameter
    private List<String> profiles;

    /**
     * A list of additional properties which will be used to filter tokens in POMs and goal files.
     *
     * @since 1.3
     */
    @Parameter
    private Map<String, String> filterProperties;

    /**
     * A comma separated list of projectname patterns to run. Specify this parameter to run individual tests by file
     * name, overriding the {@link #setupIncludes}, {@link #pomIncludes} and {@link #pomExcludes} parameters. Each
     * pattern you specify here will be used to create an include/exclude pattern formatted like
     * <code>${projectsDirectory}/<i>pattern</i></code>. To exclude a test, prefix the pattern with a '<code>!</code>'.
     * So you can just type <nobr><code>-Dinvoker.test=SimpleTest,Comp*Test,!Compare*</code></nobr> to run builds in
     * <code>${projectsDirectory}/SimpleTest</code> and <code>${projectsDirectory}/ComplexTest</code>, but not
     * <code>${projectsDirectory}/CompareTest</code>
     *
     * @since 1.1 (exclusion since 1.8)
     */
    @Parameter(property = INVOKER_TEST_PROPERTY)
    private String invokerTest;

    /**
     * Path to an alternate <code>settings.xml</code> to use for Maven invocation with all ITs. Note that the
     * <code>&lt;localRepository&gt;</code> element of this settings file is always ignored, i.e. the path given by the
     * parameter {@link #localRepositoryPath} is dominant. A project can replace this file with
     * <code>invoker.settingsFile</code> in its {@link #invokerPropertiesFile}. The user settings apply only if
     * {@link #mergeUserSettings} is enabled or neither file is set.
     *
     * @since 1.2
     */
    @Parameter(property = "invoker.settingsFile")
    private File settingsFile;

    /**
     * The <code>MAVEN_OPTS</code> environment variable to use when invoking Maven. This value can be overridden for
     * individual integration tests by using {@link #invokerPropertiesFile}.
     * <br>
     * Since the version <b>3.7.0</b> using an alternate syntax for mavenOpts, <code>@{...}</code>
     * allows late replacement of properties when the plugin is executed,
     * so properties that have been modified by other plugins will be picked up correctly.
     * <br>
     * Since version <b>3.11.0</b>, forked builds also get <code>MAVEN_SKIP_RC</code> set to <code>1</code> so that
     * <code>~/.mavenrc</code> and <code>/etc/mavenrc</code> cannot silently override this value, and
     * <code>MAVEN_ARGS</code> is cleared for the same reason (see {@link #environmentVariables}). An IT can still
     * override <code>MAVEN_SKIP_RC</code> through {@link #environmentVariables} or
     * <code>invoker.environmentVariables.MAVEN_SKIP_RC</code>.
     *
     * @since 1.2
     */
    @Parameter(property = "invoker.mavenOpts")
    private String mavenOpts;

    /**
     * Whether to start the forked builds on a lighter JVM, tuned for the short runs integration tests usually are:
     * <code>-XX:TieredStopAtLevel=1</code> limits the JIT to its fast C1 tier, and <code>-XX:+UseSerialGC</code>
     * selects the garbage collector with the lowest start-up and memory cost. This makes each forked build start
     * faster and lets more of them run in parallel, at the price of a slower peak speed, which a short build hardly
     * ever reaches.
     * <p>
     * The flags are added to <code>MAVEN_OPTS</code> of each forked build, whether it comes from {@link #mavenOpts},
     * <code>invoker.mavenOpts</code>, {@link #environmentVariables} or the environment of this build. A flag is left
     * out when <code>MAVEN_OPTS</code> already says otherwise: <code>-XX:TieredStopAtLevel=1</code> when it sets
     * <code>-XX:TieredStopAtLevel</code> or <code>-XX:&plusmn;TieredCompilation</code>, and
     * <code>-XX:+UseSerialGC</code> when it selects or deselects any collector (<code>-XX:&plusmn;Use...GC</code>).
     * <p>
     * Set this to <code>false</code> when the ITs measure performance or need the full JIT or another default
     * collector. A single IT can override this value with <code>invoker.lightweightForkedJvm</code> in its
     * {@link #invokerPropertiesFile}.
     *
     * @since 3.11.0
     */
    @Parameter(property = "invoker.lightweightForkedJvm", defaultValue = "true")
    private boolean lightweightForkedJvm;

    /**
     * The home directory of the Maven installation to use for the forked builds. Defaults to the current Maven
     * installation.
     *
     * @since 1.3
     */
    @Parameter(property = "invoker.mavenHome")
    private File mavenHome;

    /**
     * The path to the Maven executable to use. This can either be a file relative to
     * <code>${maven.home}/bin/</code>, a file relative to the test project workspace, or an
     * absolute file path.
     *
     * @since 1.8
     */
    @Parameter(property = "invoker.mavenExecutable")
    private String mavenExecutable;

    /**
     * The <code>JAVA_HOME</code> environment variable to use for forked Maven invocations. Defaults to the current Java
     * home directory.
     *
     * @since 1.3
     */
    @Parameter(property = "invoker.javaHome")
    private File javaHome;

    /**
     * The file encoding for the pre-/post-build scripts and the list files for goals and profiles.
     *
     * @since 1.2
     */
    @Parameter(property = "encoding", defaultValue = "${project.build.sourceEncoding}")
    private String encoding;

    /**
     * The bytecode level the pre-/post-build hook scripts (e.g. <code>verify.groovy</code>) are compiled to, in the
     * form the Compiler Plugin uses (<code>8</code>, <code>11</code>, <code>17</code>). When not set, the plugin uses
     * the <code>maven.compiler.release</code> property and then the <code>maven.compiler.target</code> property, each
     * looked up in the user properties (<code>-D</code>) and then in the project properties. When none of these is set,
     * or when the first one that is set asks for a newer level than the JDK running Maven can load, the hook scripts are
     * compiled to the bytecode level of that JDK.
     * <p>
     * To keep the level of the running JDK in a project that sets one of these properties, set this parameter to that
     * level explicitly, for example <code>${java.specification.version}</code>.
     *
     * @since 3.11.0
     */
    @Parameter(property = "invoker.scriptTargetBytecode")
    private String scriptTargetBytecode;

    /**
     * A flag to configure whether the test class path of the project under test should be included
     * in the class path of the pre/post-build scripts. If set to <code>false</code>, the class
     * path of script interpreter consists only of the <a href="dependencies.html">runtime
     * dependencies</a> of the Maven Invoker Plugin. If set the <code>true</code>, the project's
     * test class path will be prepended to the interpreter class path. Among others, this feature
     * allows the scripts to access utility classes from the test sources of your project.
     *
     * @since 1.2
     */
    @Parameter(property = "invoker.addTestClassPath", defaultValue = "false")
    private boolean addTestClassPath;

    /**
     * The name of an optional project-specific file that contains properties used to specify settings for an individual
     * Maven invocation. Any property present in the file will override the corresponding setting from the plugin
     * configuration. The values of the properties are filtered and may use expressions like
     * <code>${project.version}</code> to reference project properties or values from the parameter
     * {@link #filterProperties}.<p/>
     *
     * <p>
     * As of 3.2.0 it is possible to put this file in any of the ancestor folders, where properties will be inherited.
     * This way you can provide a single properties file for a group of projects
     * </p>
     *
     * <p>
     * For a complete overview of supported properties, see the
     * <a href="./examples/invoker-properties.html#available-properties">
     * Invoker Properties</a> documentation page.
     * </p>
     *
     * @since 1.2
     */
    @Parameter(property = "invoker.invokerPropertiesFile", defaultValue = "invoker.properties")
    private String invokerPropertiesFile;

    /**
     * A flag to instruct Maven to print the current version details prior to running integration
     * tests.
     *
     * @since 1.4
     */
    @Parameter(property = "invoker.showVersion", defaultValue = "false")
    private boolean showVersion;

    /**
     * Number of threads for running tests in parallel. This will be the number of maven forked process in parallel.
     * When terminated with "C", the number part is multiplied by the number of processors (cores) available
     * to the Java virtual machine. Floating point value are only accepted together with "C".</p>
     *
     * <p>Example values: "1.5C", "4"</p>
     *
     * @since 1.6
     */
    @Parameter(property = "invoker.parallelThreads", defaultValue = "1")
    private String parallelThreads;

    /**
     * If enablef and if you have a settings file configured for the execution, it will be merged
     * with your user settings.
     *
     * @since 1.6
     */
    @Parameter(property = "invoker.mergeUserSettings", defaultValue = "false")
    private boolean mergeUserSettings;

    /**
     * Additional environment variables to set on the command line.
     * <br>
     * Since version <b>3.11.0</b>, each forked IT build is isolated from the environment that invoked this plugin:
     * <code>MAVEN_ARGS</code> is cleared (so the outer run's <code>-pl</code>, <code>-P</code> and <code>-D</code>
     * flags are not appended to every IT) and <code>MAVEN_SKIP_RC</code> is set to <code>1</code> (so
     * <code>~/.mavenrc</code>/<code>/etc/mavenrc</code> cannot override <code>MAVEN_OPTS</code>). Define
     * <code>MAVEN_ARGS</code> and/or <code>MAVEN_SKIP_RC</code> here, or per invocation through
     * <code>invoker.environmentVariables.*</code> in the invoker properties, to opt back out.
     *
     * @since 1.8
     */
    @Parameter
    private Map<String, String> environmentVariables;

    /**
     * Additional variables for use in the hook scripts. The names <code>basedir</code>, <code>scriptdir</code>,
     * <code>context</code>, <code>buildLog</code> and <code>job</code> are set for each script run and cannot be
     * overridden here; the plugin logs a warning and ignores such an entry.
     *
     * @since 1.9
     */
    @Parameter
    private Map<String, String> scriptVariables;

    /**
     * The timeout to apply to tests. Any tests taking longer than this time will be aborted and
     * the test will be flagged as having failed.
     *
     * <p>If set to <code>0</code>, then no timeout is applied.
     *
     * @since 3.0.2
     */
    @Parameter(defaultValue = "0", property = "invoker.timeoutInSeconds")
    private int timeoutInSeconds;

    /**
     * Produce a test report in the JUnit XML format.
     *
     * @since 3.1.2
     */
    @Parameter(defaultValue = "false", property = "invoker.writeJunitReport")
    private boolean writeJunitReport;

    /**
     * The package name to use within any JUnit XML reports produced by this plugin.
     *
     * @since 3.1.2
     */
    @Parameter(defaultValue = "maven.invoker.it", property = "invoker.junitPackageName")
    private String junitPackageName = "maven.invoker.it";

    /**
     * A flag congiguring whether to invoke Maven projects if their sources have been modified
     * since they were last built. Only works in conjunction with <code>cloneProjectsTo</code>.
     *
     * @since 3.2.2
     */
    @Parameter(defaultValue = "false", property = "invoker.updateOnly")
    private boolean updateOnly = false;

    /**
     * Force a check for missing releases and updated snapshots on remote repositories. This is passed to the invoked
     * maven projects (it is the same as if you were to use the -U, --update-snapshots flag on the command line).
     *
     * @since 3.4.0
     */
    @Parameter(defaultValue = "false", property = "invoker.updateSnapshots")
    private boolean updateSnapshots;

    /**
     * Projects that are cloned undergo some filtering. In order to grab all projects and make sure
     * they are all filtered, projects are read and parsed. In some cases, this may not be a desired
     * behavior (especially when some pom.xml cannot be parsed by Maven directly).  In such cases,
     * the exact list of projects can be set using this field, avoiding the parsing of all pom.xml
     * files found.
     *
     * @since 3.9.0
     */
    @Parameter
    private List<String> collectedProjects;

    /**
     * Specifies the number of times a failed execution should be retried.
     * <p>
     * Rerunning is disabled when a specific project has been selected on the command line by the
     * <code>invoker.test</code> user property, e.g. <code>-Dinvoker.test=SimpleTest</code>. In such a case the plain
     * result of the selected build is expected instead of a retry of an already known failure.
     *
     * @since 3.10.0
     */
    @Parameter(defaultValue = "0", property = "invoker.rerunFailingTestsCount")
    private int rerunFailingTestsCount;

    // internal state variables

    /**
     * The scripter runner that is responsible to execute hook scripts.
     */
    private ScriptRunner scriptRunner;

    /**
     * A string used to prefix the file name of the filtered POMs in case the POMs couldn't be filtered in-place (i.e.
     * the projects were not cloned to a temporary directory), can be <code>null</code>. This will be set to
     * <code>null</code> if the POMs have already been filtered during cloning.
     */
    private String filteredPomPrefix = "interpolated-";

    /**
     * The version of Maven which is used to run the builds
     */
    private String actualMavenVersion;

    // used components - readonly parameters

    @Parameter(property = "plugin.artifacts", required = true, readonly = true)
    private List<Artifact> pluginArtifacts;

    @Parameter(defaultValue = "${project.testClasspathElements}", readonly = true)
    private List<String> testClassPath;

    @Parameter(defaultValue = "${mojoExecution}", readonly = true, required = true)
    private MojoExecution mojoExecution;

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    private MavenSession session;

    @Parameter(defaultValue = "${settings}", readonly = true, required = true)
    private Settings settings;

    private final Invoker invoker;

    private final SettingsBuilder settingsBuilder;

    private final ToolchainManager toolchainManager;

    private final InterpolatorUtils interpolatorUtils;

    /**
     * Settings files written for the current builds. They can hold passwords, so they are deleted when all builds are
     * finished; until then post-build scripts can read them.
     */
    private final Set<File> temporarySettingsFiles = ConcurrentHashMap.newKeySet();

    /**
     * Copies of settings files for post-build scripts that this instance uses. Instances of a parallel reactor share
     * a copy, so it is deleted by the last of them, see {@link #SETTINGS_COPY_USERS}.
     */
    private final Set<Path> settingsCopies = new HashSet<>();

    /** Number of instances using a copy; guarded by <code>AbstractInvokerMojo.class</code>. */
    private static final Map<Path, Integer> SETTINGS_COPY_USERS = new HashMap<>();

    public AbstractInvokerMojo(
            Invoker invoker,
            SettingsBuilder settingsBuilder,
            ToolchainManager toolchainManagerPrivate,
            InterpolatorUtils interpolatorUtils) {
        this.invoker = invoker;
        this.settingsBuilder = settingsBuilder;
        this.toolchainManager = toolchainManagerPrivate;
        this.interpolatorUtils = interpolatorUtils;
    }

    public void setCloneProjectsTo(File cloneProjectsTo) {

        Boolean isNoneValue = Optional.ofNullable(cloneProjectsTo)
                .filter(file -> !file.isDirectory())
                .map(File::getName)
                .map(name -> name.equalsIgnoreCase("none"))
                .orElse(false);

        if (isNoneValue) {
            this.cloneProjectsTo = null;
        } else {
            this.cloneProjectsTo = cloneProjectsTo;
        }
    }

    /**
     * Invokes Maven on the configured test projects.
     *
     * @throws org.apache.maven.plugin.MojoExecutionException if the goal encountered severe errors
     * @throws org.apache.maven.plugin.MojoFailureException if any of the Maven builds failed
     */
    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (skipInvocation) {
            getLog().info("Skipping invocation per configuration."
                    + " If this is incorrect, ensure the skipInvocation parameter is not set to true.");
            return;
        }

        if (encoding == null || encoding.isEmpty()) {
            getLog().warn("File encoding has not been set, using platform encoding "
                    + Charset.defaultCharset().displayName() + ", i.e. build is platform dependent!");
        }

        // done it here to prevent issues with concurrent access in case of parallel run
        if (!disableReports) {
            setupReportsFolder();
        }

        List<BuildJob> buildJobs;
        if (pom == null) {
            try {
                buildJobs = getBuildJobs();
            } catch (final IOException e) {
                throw new MojoExecutionException(
                        "Error retrieving POM list from includes, " + "excludes, and projects directory. Reason: "
                                + e.getMessage(),
                        e);
            }
        } else {
            try {
                projectsDirectory = pom.getCanonicalFile().getParentFile();
            } catch (IOException e) {
                throw new MojoExecutionException(
                        "Failed to discover projectsDirectory from " + "pom File parameter. Reason: " + e.getMessage(),
                        e);
            }

            buildJobs = Collections.singletonList(new BuildJob(pom.getName()));
        }

        if (buildJobs.isEmpty()) {
            doFailIfNoProjects();

            getLog().info("No projects were selected for execution.");
            return;
        }

        setupActualMavenVersion();

        handleScriptRunnerWithScriptClassPath();

        warnAboutUnsupportedInvokerProperties(buildJobs);

        File projectsDir = projectsDirectory;

        if (cloneProjectsTo == null && "maven-plugin".equals(project.getPackaging())) {
            cloneProjectsTo = new File(project.getBuild().getDirectory(), "its");
        }

        if (updateOnly) {
            if (cloneProjectsTo == null) {
                getLog().warn("updateOnly functionality is not supported without cloning the projects");
            } else if (lastModifiedRecursive(projectsDirectory) <= lastModifiedRecursive(cloneProjectsTo)) {
                getLog().debug("Skipping invocation as cloned projects are up-to-date "
                        + "and updateOnly parameter is set to true.");
                return;
            } else {
                getLog().debug("Cloned projects are out of date");
            }
        }

        if (cloneProjectsTo != null) {
            Collection<String> collectedProjects = this.collectedProjects;
            if (collectedProjects == null) {
                collectedProjects = new LinkedHashSet<>();
                for (BuildJob buildJob : buildJobs) {
                    collectProjects(projectsDirectory, buildJob.getProject(), collectedProjects, true);
                }
            }
            cloneProjects(collectedProjects);
            addMissingDotMvnDirectory(cloneProjectsTo, buildJobs);
            projectsDir = cloneProjectsTo;
        } else {
            getLog().warn("Filtering of parent/child POMs is not supported without cloning the projects");
        }

        // First run setup jobs.
        List<BuildJob> setupBuildJobs = getSetupJobs(buildJobs);

        if (!setupBuildJobs.isEmpty()) {
            // Run setup jobs in single thread mode.
            //
            // Jobs are ordered according to ordinal value from invoker.properties
            getLog().info("Running " + setupBuildJobs.size() + " setup job" + (setupBuildJobs.size() < 2 ? "" : "s")
                    + ":");
            runBuildsWithRetry(projectsDir, setupBuildJobs, 1);
            getLog().info("Setup done.");
        }

        List<BuildJob> nonSetupBuildJobs = getNonSetupJobs(buildJobs);

        if (setupBuildJobs.isEmpty() || setupBuildJobs.stream().allMatch(BuildJob::isNotError)) {
            // We will run the non setup jobs with the configured
            // parallelThreads number.
            runBuildsWithRetry(projectsDir, nonSetupBuildJobs, getParallelThreadsCount());
        } else {
            for (BuildJob buildJob : nonSetupBuildJobs) {
                buildJob.setResult(BuildJob.Result.SKIPPED);
                buildJob.setFailureMessage("Skipped due to setup job(s) failure");
                writeBuildReport(buildJob);
            }
        }

        writeSummaryFile(buildJobs);
        processResults(new InvokerSession(buildJobs));
    }

    /**
     * Determines how many times a failed job should be rerun, rerunning is disabled for projects
     * selected on the command line.
     *
     * @return the number of reruns of a failed job
     */
    int getRerunFailingTestsCount() {
        if (rerunFailingTestsCount > 0 && session.getUserProperties().containsKey(INVOKER_TEST_PROPERTY)) {
            getLog().debug("Rerunning of failed jobs is disabled when the " + INVOKER_TEST_PROPERTY
                    + " user property is used");
            return 0;
        }
        return rerunFailingTestsCount;
    }

    void runBuildsWithRetry(File projectsDir, List<BuildJob> buildJobs, int runWithParallelThreads)
            throws MojoExecutionException {
        List<BuildJob> jobsToExecute = buildJobs;
        int executionCount = 0;
        int rerunCount = getRerunFailingTestsCount();
        do {
            if (executionCount > 0) {
                getLog().warn("Rerunning " + jobsToExecute.size() + " failed job"
                        + (jobsToExecute.size() < 2 ? "" : "s"));
            }

            executionCount++;

            // set current execution count for jobs
            for (BuildJob buildJob : jobsToExecute) {
                buildJob.setExecutionCount(executionCount);
            }

            try {
                runBuilds(projectsDir, jobsToExecute, runWithParallelThreads);
            } finally {
                deleteTemporarySettingsFiles();
            }
            jobsToExecute = getFailedJobs(jobsToExecute);
            if (getLog().isDebugEnabled()) {
                getLog().debug("Execution count: " + executionCount + ", failed jobs: "
                        + jobsToExecute.stream().map(BuildJob::getProject).collect(Collectors.joining(", ", "[", "]")));
            }
        } while (executionCount <= rerunCount && !jobsToExecute.isEmpty());
    }

    /**
     * We need add missing {@code .mnvn} directories for executing projects
     *
     * @param projectsDir base of projects
     * @param buildJobs list of discovered jobs
     */
    private void addMissingDotMvnDirectory(File projectsDir, List<BuildJob> buildJobs) throws MojoExecutionException {
        for (BuildJob buildJob : buildJobs) {
            Path projectPath = projectsDir.toPath().resolve(buildJob.getProject());

            if (Files.isRegularFile(projectPath)) {
                projectPath = projectPath.getParent();
            }

            Path mvnDotPath = projectPath.resolve(".mvn");
            if (!Files.exists(mvnDotPath)) {
                try {
                    Files.createDirectories(mvnDotPath);
                } catch (IOException e) {
                    throw new MojoExecutionException(e.getMessage(), e);
                }
            }
        }
    }

    private void setupActualMavenVersion() throws MojoExecutionException {
        if (mavenHome != null) {
            try {
                actualMavenVersion = SelectorUtils.getMavenVersion(mavenHome);
            } catch (IOException e) {
                throw new MojoExecutionException(e.getMessage(), e);
            }
        } else {
            actualMavenVersion = SelectorUtils.getMavenVersion();
        }
    }

    /**
     * Find the latest lastModified recursively within a directory structure.
     *
     * @param file the root file to check.
     * @return the latest lastModified time found.
     */
    private long lastModifiedRecursive(File file) {
        long lastModified = file.lastModified();

        final File[] entries = file.listFiles();

        if (entries != null) {
            for (File entry : entries) {
                lastModified = Math.max(lastModified, lastModifiedRecursive(entry));
            }
        }

        return lastModified;
    }

    /**
     * This will create the necessary folders for the reports.
     *
     * @throws MojoExecutionException in case of failure during creation of the reports folder.
     */
    private void setupReportsFolder() throws MojoExecutionException {
        // If it exists from previous run...
        if (reportsDirectory.exists()) {
            try {
                FileUtils.deleteDirectory(reportsDirectory);
            } catch (IOException e) {
                throw new MojoExecutionException(
                        "Failure while trying to delete " + reportsDirectory.getAbsolutePath(), e);
            }
        }
        if (!reportsDirectory.mkdirs()) {
            throw new MojoExecutionException("Failure while creating the " + reportsDirectory.getAbsolutePath());
        }
    }

    private List<BuildJob> getSetupJobs(List<BuildJob> buildJobs) {
        return buildJobs.stream()
                .filter(buildJob -> buildJob.getType().equals(BuildJob.Type.SETUP))
                .collect(Collectors.toList());
    }

    private List<BuildJob> getNonSetupJobs(List<BuildJob> buildJobs) {
        return buildJobs.stream()
                .filter(buildJob -> !buildJob.getType().equals(BuildJob.Type.SETUP))
                .collect(Collectors.toList());
    }

    private List<BuildJob> getFailedJobs(List<BuildJob> buildJobs) {
        return buildJobs.stream().filter(buildJob -> !buildJob.isNotError()).collect(Collectors.toList());
    }

    private void handleScriptRunnerWithScriptClassPath() {
        final List<String> scriptClassPath;
        if (addTestClassPath) {
            scriptClassPath = new ArrayList<>(testClassPath);
            for (Artifact pluginArtifact : pluginArtifacts) {
                scriptClassPath.remove(pluginArtifact.getFile().getAbsolutePath());
            }
        } else {
            scriptClassPath = null;
        }
        scriptRunner = new ScriptRunner();
        scriptRunner.setScriptEncoding(encoding);
        scriptRunner.setBeanShellWarning(beanShellWarning);
        scriptRunner.setGlobalVariable("localRepositoryPath", localRepositoryPath);
        scriptRunner.setGlobalVariable("mavenVersion", actualMavenVersion);
        warnAboutOverriddenScriptVariables();
        if (scriptVariables != null) {
            scriptVariables.forEach((key, value) -> {
                if (!PER_RUN_SCRIPT_VARIABLES.contains(key)) {
                    scriptRunner.setGlobalVariable(key, value);
                }
            });
        }
        scriptRunner.setClassPath(scriptClassPath);

        String targetBytecode = resolveScriptTargetBytecode();
        if (targetBytecode != null) {
            getLog().debug("Compiling hook scripts to bytecode level " + targetBytecode);
            scriptRunner.setTargetBytecode(targetBytecode);
        }
    }

    /**
     * Warns about each entry of {@link #scriptVariables} that the plugin or the script interpreter sets for every
     * script run, which makes the configured value dead.
     */
    void warnAboutOverriddenScriptVariables() {
        if (scriptVariables == null) {
            return;
        }
        scriptVariables.keySet().stream()
                .filter(PER_RUN_SCRIPT_VARIABLES::contains)
                .sorted()
                .forEach(name -> getLog().warn("The scriptVariables entry '" + name
                        + "' is ignored, the hook scripts get their own value for this name for every run"));
    }

    /**
     * Resolves the bytecode level for the hook scripts: the explicit {@link #scriptTargetBytecode} parameter, then
     * <code>maven.compiler.release</code>, then <code>maven.compiler.target</code>. A project can compile for a newer
     * Java than the one running Maven, for example with a toolchain, but the scripts run in this JVM, so when the
     * first property that is set asks for a level that this JVM can't load, the level of this JVM is used and the next
     * property is not tried.
     *
     * @return The bytecode level, or <code>null</code> to compile to the level of the running JDK.
     */
    private String resolveScriptTargetBytecode() {
        if (scriptTargetBytecode != null && !scriptTargetBytecode.isEmpty()) {
            return scriptTargetBytecode;
        }
        for (String property : new String[] {"maven.compiler.release", "maven.compiler.target"}) {
            String value = lookupProperty(property);
            if (value != null && !value.isEmpty()) {
                if (isNewerThanRunningJdk(value)) {
                    getLog().debug("Compiling hook scripts to the bytecode level of the JDK running Maven, because "
                            + property + " " + value + " is newer");
                    return null;
                }
                return value;
            }
        }
        return null;
    }

    private static boolean isNewerThanRunningJdk(String level) {
        // a level without a number is never newer: Groovy ignores a level it does not know and keeps that of the JDK
        return SelectorUtils.compareVersions(
                        parseLevel(level), parseLevel(System.getProperty("java.specification.version")))
                > 0;
    }

    private static List<Integer> parseLevel(String level) {
        // 1.8 and 8 are the same level
        return SelectorUtils.parseVersion(level.startsWith("1.") ? level.substring(2) : level);
    }

    /**
     * Looks a property up the way a <code>${...}</code> plugin parameter expression does: user properties first, then
     * system properties, then the project properties.
     */
    private String lookupProperty(String name) {
        String value = session.getUserProperties().getProperty(name);
        if (value == null) {
            value = session.getSystemProperties().getProperty(name);
        }
        if (value == null) {
            value = project.getProperties().getProperty(name);
        }
        return value;
    }

    private void writeSummaryFile(List<BuildJob> buildJobs) throws MojoExecutionException {

        File summaryReportFile = new File(reportsDirectory, "invoker-summary.txt");

        try (Writer writer = new BufferedWriter(
                new OutputStreamWriter(Files.newOutputStream(summaryReportFile.toPath()), Charset.defaultCharset()))) {
            for (BuildJob buildJob : buildJobs) {
                if (!BuildJob.Result.SUCCESS.equals(buildJob.getResult())) {
                    writer.append(buildJob.getResult());
                    writer.append(" [");
                    writer.append(buildJob.getProject());
                    writer.append("] ");
                    if (buildJob.getFailureMessage() != null) {
                        writer.append(" ");
                        writer.append(buildJob.getFailureMessage());
                    }
                    writer.append("\n");
                }
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to write summary report " + summaryReportFile, e);
        }
    }

    protected void doFailIfNoProjects() throws MojoFailureException {
        // should only be used during run and verify
    }

    /**
     * Processes the results of invoking the build jobs.
     *
     * @param invokerSession The session with the build jobs, must not be <code>null</code>.
     * @throws MojoFailureException If the mojo had failed as a result of invoking the build jobs.
     * @since 1.4
     */
    abstract void processResults(InvokerSession invokerSession) throws MojoFailureException;

    /**
     * Collects all projects locally reachable from the specified project. The method will as such try to read the POM
     * and recursively follow its parent/module elements.
     *
     * @param projectsDir The base directory of all projects, must not be <code>null</code>.
     * @param projectPath The relative path of the current project, can denote either the POM or its base directory,
     *            must not be <code>null</code>.
     * @param projectPaths The set of already collected projects to add new projects to, must not be <code>null</code>.
     *            This set will hold the relative paths to either a POM file or a project base directory.
     * @param included A flag indicating whether the specified project has been explicitly included via the parameter
     *            {@link #pomIncludes}. Such projects will always be added to the result set even if there is no
     *            corresponding POM.
     * @throws org.apache.maven.plugin.MojoExecutionException If the project tree could not be traversed.
     */
    private void collectProjects(
            File projectsDir, String projectPath, Collection<String> projectPaths, boolean included)
            throws MojoExecutionException {
        projectPath = projectPath.replace('\\', '/');
        File pomFile = new File(projectsDir, projectPath);
        if (pomFile.isDirectory()) {
            pomFile = new File(pomFile, "pom.xml");
            if (!pomFile.exists()) {
                if (included) {
                    projectPaths.add(projectPath);
                }
                return;
            }
            if (!projectPath.endsWith("/")) {
                projectPath += '/';
            }
            projectPath += "pom.xml";
        } else if (!pomFile.isFile()) {
            return;
        }
        if (!projectPaths.add(projectPath)) {
            return;
        }
        getLog().debug("Collecting parent/child projects of " + projectPath);

        Model model = PomUtils.loadPom(pomFile);

        try {
            String projectsRoot = projectsDir.getCanonicalPath();
            String projectDir = pomFile.getParent();

            String parentPath = "../pom.xml";
            if (model.getParent() != null && isNotEmpty(model.getParent().getRelativePath())) {
                parentPath = model.getParent().getRelativePath();
            }
            String parent = relativizePath(new File(projectDir, parentPath), projectsRoot);
            if (parent != null) {
                collectProjects(projectsDir, parent, projectPaths, false);
            }

            Collection<String> modulePaths = new LinkedHashSet<>(model.getModules());

            model.getProfiles().forEach(profile -> modulePaths.addAll(profile.getModules()));

            for (String modulePath : modulePaths) {
                String module = relativizePath(new File(projectDir, modulePath), projectsRoot);
                if (module != null) {
                    collectProjects(projectsDir, module, projectPaths, false);
                }
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to analyze POM: " + pomFile, e);
        }
    }

    private boolean isNotEmpty(String s) {
        return Objects.nonNull(s) && !s.isEmpty();
    }

    /**
     * Copies the specified projects to the directory given by {@link #cloneProjectsTo}. A project may either be denoted
     * by a path to a POM file or merely by a path to a base directory. During cloning, the POM files will be filtered.
     *
     * @param projectPaths The paths to the projects to clone, relative to the projects directory, must not be
     *            <code>null</code> nor contain <code>null</code> elements.
     * @throws org.apache.maven.plugin.MojoExecutionException If the projects could not be copied/filtered.
     */
    void cloneProjects(Collection<String> projectPaths) throws MojoExecutionException {
        if (!cloneProjectsTo.mkdirs() && cloneClean) {
            try {
                FileUtils.cleanDirectory(cloneProjectsTo);
            } catch (IOException e) {
                throw new MojoExecutionException(
                        "Could not clean the cloneProjectsTo directory. Reason: " + e.getMessage(), e);
            }
        }

        // determine project directories to clone
        Collection<String> dirs = new LinkedHashSet<>();
        for (String projectPath : projectPaths) {
            if (!new File(projectsDirectory, projectPath).isDirectory()) {
                projectPath = getParentPath(projectPath);
            }
            dirs.add(projectPath);
        }

        boolean filter;

        // clone project directories
        try {
            filter = !cloneProjectsTo.getCanonicalFile().equals(projectsDirectory.getCanonicalFile());

            List<String> clonedSubpaths = new ArrayList<>();

            for (String subpath : dirs) {
                // skip this project if its parent directory is also scheduled for cloning
                if (!".".equals(subpath) && dirs.contains(getParentPath(subpath))) {
                    continue;
                }

                // avoid copying subdirs that are already cloned.
                if (!alreadyCloned(subpath, clonedSubpaths)) {
                    // avoid creating new files that point to dir/.
                    if (".".equals(subpath)) {
                        String cloneSubdir = relativizePath(cloneProjectsTo, projectsDirectory.getCanonicalPath());

                        // avoid infinite recursion if the cloneTo path is a subdirectory.
                        if (cloneSubdir != null) {
                            File temp = Files.createTempDirectory("pre-invocation-clone.")
                                    .toFile();

                            copyDirectoryStructure(projectsDirectory, temp);

                            FileUtils.deleteDirectory(new File(temp, cloneSubdir));

                            copyDirectoryStructure(temp, cloneProjectsTo);
                        } else {
                            copyDirectoryStructure(projectsDirectory, cloneProjectsTo);
                        }
                    } else {
                        File srcDir = new File(projectsDirectory, subpath);
                        File dstDir = new File(cloneProjectsTo, subpath);
                        copyDirectoryStructure(srcDir, dstDir);
                    }

                    clonedSubpaths.add(subpath);
                }
            }
        } catch (IOException e) {
            throw new MojoExecutionException(
                    "Failed to clone projects from: " + projectsDirectory + " to: " + cloneProjectsTo + ". Reason: "
                            + e.getMessage(),
                    e);
        }

        // filter cloned POMs
        if (filter) {
            for (String projectPath : projectPaths) {
                // a project is denoted either by a path to its POM file or merely by a path to its base directory
                File projectFile = new File(cloneProjectsTo, projectPath);
                if (projectFile.isFile()) {
                    buildInterpolatedFile(projectFile, projectFile);
                }
                File baseDir = projectFile.isDirectory() ? projectFile : projectFile.getParentFile();

                // MINVOKER-186
                // The following is a temporary solution to support Maven 3.3.1 (.mvn/extensions.xml) filtering
                // Will be replaced by MINVOKER-117 with general filtering mechanism
                File extensionsFile = new File(new File(baseDir, ".mvn"), "extensions.xml");
                if (extensionsFile.isFile()) {
                    buildInterpolatedFile(extensionsFile, extensionsFile);
                }
                // END MINVOKER-186
            }
            filteredPomPrefix = null;
        }
    }

    /**
     * Gets the parent path of the specified relative path.
     *
     * @param path The relative path whose parent should be retrieved, must not be <code>null</code>.
     * @return The parent path or "." if the specified path has no parent, never <code>null</code>.
     */
    private String getParentPath(String path) {
        int lastSep = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return lastSep < 0 ? "." : path.substring(0, lastSep);
    }

    /**
     * Copied a directory structure with default exclusions (.svn, CVS, etc)
     *
     * @param sourceDir The source directory to copy, must not be <code>null</code>.
     * @param destDir The target directory to copy to, must not be <code>null</code>.
     * @throws java.io.IOException If the directory structure could not be copied.
     */
    private void copyDirectoryStructure(File sourceDir, File destDir) throws IOException {
        DirectoryScanner scanner = new DirectoryScanner();
        scanner.setBasedir(sourceDir);
        if (!cloneAllFiles) {
            scanner.addDefaultExcludes();
        }
        scanner.scan();

        /*
         * NOTE: Make sure the destination directory is always there (even if empty) to support POM-less ITs.
         */
        Files.createDirectories(destDir.toPath());
        // Create all the directories, including any symlinks present in source
        FileUtils.mkDirs(sourceDir, scanner.getIncludedDirectories(), destDir);

        for (String includedFile : scanner.getIncludedFiles()) {
            File sourceFile = new File(sourceDir, includedFile);
            File destFile = new File(destDir, includedFile);
            if (NioFiles.isSymbolicLink(sourceFile)) {
                NioFiles.createSymbolicLink(destFile, NioFiles.readSymbolicLink(sourceFile));
            } else {
                FileUtils.copyFile(sourceFile, destFile);
            }

            // ensure clone project must be writable for additional changes
            destFile.setWritable(true);
        }
    }

    /**
     * Determines whether the specified sub path has already been cloned, i.e. whether one of its ancestor directories
     * was already cloned.
     *
     * @param subpath The sub path to check, must not be <code>null</code>.
     * @param clonedSubpaths The list of already cloned paths, must not be <code>null</code> nor contain
     *            <code>null</code> elements.
     * @return <code>true</code> if the specified path has already been cloned, <code>false</code> otherwise.
     */
    static boolean alreadyCloned(String subpath, List<String> clonedSubpaths) {
        for (String path : clonedSubpaths) {
            if (".".equals(path) || subpath.equals(path) || subpath.startsWith(path + File.separator)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Runs the specified build jobs.
     *
     * @param projectsDir The base directory of all projects, must not be <code>null</code>.
     * @param buildJobs The build jobs to run must not be <code>null</code> nor contain <code>null</code> elements.
     * @throws org.apache.maven.plugin.MojoExecutionException If any build could not be launched.
     */
    private void runBuilds(final File projectsDir, List<BuildJob> buildJobs, int runWithParallelThreads)
            throws MojoExecutionException {
        if (!localRepositoryPath.exists()) {
            localRepositoryPath.mkdirs();
        }

        // -----------------------------------------------
        // interpolate settings file
        // -----------------------------------------------

        File interpolatedSettingsFile = interpolateSettings(settingsFile);

        final File mergedSettingsFile = mergeSettings(interpolatedSettingsFile);

        final CharSequence actualJreVersion;
        // @todo if ( javaVersions ) ... to be picked up from toolchains
        if (javaHome != null) {
            actualJreVersion = resolveExternalJreVersion();
        } else {
            actualJreVersion = SelectorUtils.getJreVersion();
        }

        final Path projectsPath = this.projectsDirectory.toPath();

        Set<Path> folderGroupSet = new HashSet<>();
        folderGroupSet.add(Paths.get("."));
        for (BuildJob buildJob : buildJobs) {
            Path p = Paths.get(buildJob.getProject());

            if (Files.isRegularFile(projectsPath.resolve(p))) {
                p = p.getParent();
            }

            if (p != null) {
                p = p.getParent();
            }

            while (p != null && folderGroupSet.add(p)) {
                p = p.getParent();
            }
        }

        List<Path> folderGroup = new ArrayList<>(folderGroupSet);
        folderGroup.sort(null);

        final Map<Path, Properties> globalInvokerProperties = new HashMap<>();

        for (Path path : folderGroup) {
            Properties ancestorProperties =
                    globalInvokerProperties.get(projectsPath.resolve(path).getParent());

            Path currentInvokerProperties = projectsPath.resolve(path).resolve(invokerPropertiesFile);

            Properties currentProperties;
            if (Files.isRegularFile(currentInvokerProperties)) {
                if (ancestorProperties != null) {
                    currentProperties = new Properties(ancestorProperties);

                } else {
                    currentProperties = new Properties();
                }
            } else {
                currentProperties = ancestorProperties;
            }

            if (Files.isRegularFile(currentInvokerProperties)) {
                try (InputStream in = Files.newInputStream(currentInvokerProperties)) {
                    currentProperties.load(in);
                } catch (IOException e) {
                    throw new MojoExecutionException("Failed to read invoker properties: " + currentInvokerProperties);
                }
            }

            if (currentProperties != null) {
                globalInvokerProperties.put(projectsPath.resolve(path).normalize(), currentProperties);
            }
        }

        if (runWithParallelThreads > 1) {
            getLog().info("use parallelThreads " + runWithParallelThreads);
        }

        JobExecutor jobExecutor = new JobExecutor(buildJobs, runWithParallelThreads);
        jobExecutor.forEach(job -> {
            Path ancestorFolder = getAncestorFolder(projectsPath.resolve(job.getProject()));

            runBuild(
                    projectsDir,
                    job,
                    mergedSettingsFile,
                    javaHome,
                    actualJreVersion,
                    globalInvokerProperties.get(ancestorFolder));
        });
    }

    // package-private for tests
    void deleteTemporarySettingsFiles() {
        temporarySettingsFiles.forEach(File::delete);
        temporarySettingsFiles.clear();
        synchronized (AbstractInvokerMojo.class) {
            for (Path copy : settingsCopies) {
                if (SETTINGS_COPY_USERS.merge(copy, -1, Integer::sum) <= 0) {
                    SETTINGS_COPY_USERS.remove(copy);
                    try {
                        Files.deleteIfExists(copy);
                    } catch (IOException e) {
                        getLog().debug("Could not delete " + copy, e);
                    }
                }
            }
            settingsCopies.clear();
        }
    }

    private Path getAncestorFolder(Path p) {
        Path ancestor = p;
        if (Files.isRegularFile(ancestor)) {
            ancestor = ancestor.getParent();
        }
        if (ancestor != null) {
            ancestor = ancestor.getParent();
        }
        return ancestor;
    }

    /**
     * Interpolate settings.xml file. The result is a temporary file, because settings files with the same name can be in
     * use at the same time. Post-build scripts can read a copy with a fixed name in <code>cloneProjectsTo</code> or
     * next to the original.
     *
     * @param settingsFile a settings file
     *
     * @return The interpolated settings.xml file.
     * @throws MojoExecutionException in case of a problem.
     */
    private File interpolateSettings(File settingsFile) throws MojoExecutionException {
        if (settingsFile == null) {
            return null;
        }
        try {
            File interpolatedSettingsFile = createTemporarySettingsFile();
            buildInterpolatedFile(settingsFile, interpolatedSettingsFile);
            Path copy = new File(
                            cloneProjectsTo != null ? cloneProjectsTo : settingsFile.getParentFile(),
                            "interpolated-" + settingsFile.getName())
                    .toPath()
                    .toAbsolutePath()
                    .normalize();
            // modules of a parallel build can write the same copy; the last writer wins
            synchronized (AbstractInvokerMojo.class) {
                if (cloneProjectsTo == null && Files.exists(copy) && !SETTINGS_COPY_USERS.containsKey(copy)) {
                    // it can be a settings file of the user, or left behind by a killed build
                    getLog().warn(
                                    "Not replacing the existing file " + copy
                                            + ", post-build scripts can read outdated settings from it. Delete it if you do not need it.");
                } else {
                    if (settingsCopies.add(copy)) {
                        SETTINGS_COPY_USERS.merge(copy, 1, Integer::sum);
                        // for a build that is stopped with Ctrl+C
                        copy.toFile().deleteOnExit();
                    }
                    Files.copy(interpolatedSettingsFile.toPath(), copy, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            return interpolatedSettingsFile;
        } catch (IOException e) {
            throw new MojoExecutionException("Could not create interpolated settings.xml", e);
        }
    }

    /**
     * Merge the settings file
     *
     * @param interpolatedSettingsFile The interpolated settings file.
     * @return The merged settings file.
     * @throws MojoExecutionException Fail the build in case the merged settings file can't be created.
     */
    private File mergeSettings(File interpolatedSettingsFile) throws MojoExecutionException {
        File mergedSettingsFile;
        // MINVOKER-293: always start from the filtered clone, not the raw settings of the invoking
        // process, so a profile activated on the outer command line (-P) never leaks into the
        // settings.xml written for the IT builds unless that settings.xml declares it itself.
        Settings mergedSettings = cloneSettings();
        if (mergeUserSettings) {
            if (interpolatedSettingsFile != null) {
                // Have to merge the specified settings file (dominant) and the one of the invoking Maven process
                try {
                    SettingsBuildingRequest request = new DefaultSettingsBuildingRequest();
                    request.setGlobalSettingsFile(interpolatedSettingsFile);

                    Settings dominantSettings = settingsBuilder.build(request).getEffectiveSettings();
                    SettingsUtils.merge(dominantSettings, mergedSettings, TrackableBase.USER_LEVEL);

                    mergedSettings = dominantSettings;
                    getLog().debug("Merged specified settings file with settings of invoking process");
                } catch (SettingsBuildingException e) {
                    throw new MojoExecutionException("Could not read specified settings file", e);
                }
            }
        }

        if (interpolatedSettingsFile != null && !mergeUserSettings) {
            mergedSettingsFile = interpolatedSettingsFile;
        } else {
            try {
                mergedSettingsFile = writeMergedSettingsFile(mergedSettings);
            } catch (IOException e) {
                throw new MojoExecutionException("Could not create temporary file for invoker settings.xml", e);
            }
        }
        return mergedSettingsFile;
    }

    /**
     * Creates an empty file that is deleted after the builds, even if writing to it fails.
     */
    private File createTemporarySettingsFile() throws IOException {
        File temporarySettingsFile =
                Files.createTempFile("invoker-settings", ".xml").toFile();
        temporarySettingsFiles.add(temporarySettingsFile);
        return temporarySettingsFile;
    }

    private File writeMergedSettingsFile(Settings mergedSettings) throws IOException {
        File mergedSettingsFile = createTemporarySettingsFile();

        SettingsXpp3Writer settingsWriter = new SettingsXpp3Writer();

        // the writer encodes the stream in the encoding it puts in the XML declaration
        try (OutputStream outputStream = Files.newOutputStream(mergedSettingsFile.toPath())) {
            settingsWriter.write(outputStream, mergedSettings);
        }

        if (getLog().isDebugEnabled()) {
            getLog().debug("Created temporary file for invoker settings.xml: " + mergedSettingsFile.getAbsolutePath());
        }
        return mergedSettingsFile;
    }

    private Settings cloneSettings() {
        Settings recessiveSettings = SettingsUtils.copySettings(this.settings);

        // MINVOKER-133: reset sourceLevelSet
        resetSourceLevelSet(recessiveSettings);
        for (Mirror mirror : recessiveSettings.getMirrors()) {
            resetSourceLevelSet(mirror);
        }
        for (Server server : recessiveSettings.getServers()) {
            resetSourceLevelSet(server);
        }
        for (Proxy proxy : recessiveSettings.getProxies()) {
            resetSourceLevelSet(proxy);
        }
        for (Profile profile : recessiveSettings.getProfiles()) {
            resetSourceLevelSet(profile);
        }

        // MINVOKER-293: a settings.xml may only activate a profile that it declares itself, so drop any
        // active profile id (e.g. one activated with -P on the outer command line) that is not among the
        // profiles copied into this settings instance. Otherwise it would unintentionally activate a
        // same-named profile in an IT project.
        Set<String> declaredProfileIds =
                recessiveSettings.getProfiles().stream().map(Profile::getId).collect(Collectors.toSet());
        List<String> retainedActiveProfiles = new ArrayList<>();
        for (String activeProfile : recessiveSettings.getActiveProfiles()) {
            if (declaredProfileIds.contains(activeProfile)) {
                retainedActiveProfiles.add(activeProfile);
            } else {
                getLog().debug("Dropping active profile '" + activeProfile
                        + "' from settings.xml written for IT builds: not declared in the copied settings");
            }
        }
        recessiveSettings.setActiveProfiles(retainedActiveProfiles);

        return recessiveSettings;
    }

    private void resetSourceLevelSet(TrackableBase trackable) {
        try {
            ReflectionUtils.setVariableValueInObject(trackable, "sourceLevelSet", Boolean.FALSE);
            getLog().debug("sourceLevelSet: "
                    + ReflectionUtils.getValueIncludingSuperclasses("sourceLevelSet", trackable));
        } catch (IllegalAccessException e) {
            // noop
        }
    }

    private CharSequence resolveExternalJreVersion() {
        Artifact pluginArtifact =
                mojoExecution.getMojoDescriptor().getPluginDescriptor().getPluginArtifact();
        pluginArtifact.getFile();

        Commandline commandLine = new Commandline();
        commandLine.setExecutable(new File(javaHome, "bin/java").getAbsolutePath());
        commandLine.createArg().setValue("-cp");
        commandLine.createArg().setFile(pluginArtifact.getFile());
        commandLine.createArg().setValue(SystemPropertyPrinter.class.getName());
        commandLine.createArg().setValue("java.version");

        final StringBuilder actualJreVersion = new StringBuilder();
        StreamConsumer consumer = actualJreVersion::append;
        try {
            CommandLineUtils.executeCommandLine(commandLine, consumer, null);
        } catch (CommandLineException e) {
            getLog().warn(e.getMessage());
        }
        return actualJreVersion;
    }

    /**
     * Interpolate the pom file.
     *
     * @param pomFile The pom file.
     * @param basedir The base directory.
     * @return interpolated pom file location in case we have interpolated the pom file otherwise the original pom file
     *         will be returned.
     * @throws MojoExecutionException
     */
    private File interpolatePomFile(File pomFile, File basedir) throws MojoExecutionException {
        File interpolatedPomFile = null;
        if (pomFile != null) {
            if (filteredPomPrefix != null && !filteredPomPrefix.isEmpty()) {
                interpolatedPomFile = new File(basedir, filteredPomPrefix + pomFile.getName());
                buildInterpolatedFile(pomFile, interpolatedPomFile);
            } else {
                interpolatedPomFile = pomFile;
            }
        }
        return interpolatedPomFile;
    }

    /**
     * Runs the specified project.
     *
     * @param projectsDir The base directory of all projects, must not be <code>null</code>.
     * @param buildJob The build job to run, must not be <code>null</code>.
     * @param settingsFile The (already interpolated) user settings file for the build, may be <code>null</code> to use
     *            the current user settings.
     * @param globalInvokerProperties
     * @throws org.apache.maven.plugin.MojoExecutionException If the project could not be launched.
     */
    void runBuild(
            File projectsDir,
            BuildJob buildJob,
            File settingsFile,
            File actualJavaHome,
            CharSequence actualJreVersion,
            Properties globalInvokerProperties)
            throws MojoExecutionException {
        // FIXME: Think about the following code part -- START
        File pomFile = new File(projectsDir, buildJob.getProject());
        File basedir;
        if (pomFile.isDirectory()) {
            basedir = pomFile;
            pomFile = new File(basedir, "pom.xml");
            if (!pomFile.exists()) {
                pomFile = null;
            } else {
                buildJob.setProject(buildJob.getProject() + File.separator + "pom.xml");
            }
        } else {
            basedir = pomFile.getParentFile();
        }

        // FIXME: Think about the following code part -- ^^^^^^^ END

        // every console line emitted on behalf of this job carries its project path, so the output of jobs
        // running in parallel stays attributable when it interleaves (MINVOKER-684)
        String logPrefix = "[" + buildJob.getProject() + "] ";

        getLog().info(logPrefix + "starting");

        // a rerun reuses the job, so the start and the times of the previous execution must not be reported again
        buildJob.setStartTime(null);
        buildJob.setTime(0);
        buildJob.setPreBuildHookTime(0);
        buildJob.setMavenTime(0);
        buildJob.setPostBuildHookTime(0);

        File interpolatedPomFile = null;
        try {
            // inside the try, so that a job that cannot even be set up is written to the report as an error
            interpolatedPomFile = interpolatePomFile(pomFile, basedir);

            InvokerProperties invokerProperties = getInvokerProperties(basedir, globalInvokerProperties);

            // let's set what details we can
            buildJob.setName(invokerProperties.getJobName());
            buildJob.setDescription(invokerProperties.getJobDescription());

            int selection = getSelection(invokerProperties, actualJreVersion);
            if (selection == 0) {
                long startTime = System.currentTimeMillis();
                buildJob.setStartTime(Instant.ofEpochMilli(startTime).toString());
                boolean executed;

                FileLogger buildLogger = setupBuildLogFile(basedir, buildJob.getExecutionCount(), logPrefix);
                if (buildLogger != null) {
                    buildJob.setBuildlog(buildLogger.getOutputFile().getAbsolutePath());
                }

                try {
                    executed = runBuild(
                            basedir,
                            interpolatedPomFile,
                            settingsFile,
                            actualJavaHome,
                            invokerProperties,
                            buildLogger,
                            buildJob);
                } finally {
                    long elapsedTime = System.currentTimeMillis() - startTime;
                    buildJob.setTime(elapsedTime / ONE_SECOND);

                    if (buildLogger != null) {
                        buildLogger.close();
                    }
                }

                if (executed) {
                    buildJob.setResult(BuildJob.Result.SUCCESS);
                    buildJob.setFailureMessage(null);

                    if (!suppressSummaries) {
                        getLog().info(buffer().a(logPrefix).success("SUCCESS").a(' ') + "("
                                + formatElapsedTime(buildJob.getTime()) + ")");
                    }
                } else {
                    buildJob.setResult(BuildJob.Result.SKIPPED);

                    if (!suppressSummaries) {
                        getLog().info(buffer().a(logPrefix).warning("SKIPPED").a(' ') + "("
                                + formatElapsedTime(buildJob.getTime()) + ")");
                    }
                }
            } else {
                buildJob.setResult(BuildJob.Result.SKIPPED);

                List<String> messages = new ArrayList<>();

                if (selection == Selector.SELECTOR_MULTI) {
                    messages.add("non-matching selectors");
                } else {
                    if ((selection & Selector.SELECTOR_MAVENVERSION) != 0) {
                        messages.add("Maven version");
                    }
                    if ((selection & Selector.SELECTOR_JREVERSION) != 0) {
                        messages.add("JRE version");
                    }
                    if ((selection & Selector.SELECTOR_OSFAMILY) != 0) {
                        messages.add("OS");
                    }
                    if ((selection & Selector.SELECTOR_TOOLCHAIN) != 0) {
                        messages.add("Toolchain");
                    }
                }

                String message = String.join(", ", messages);
                if (!suppressSummaries) {
                    getLog().info(buffer().a(logPrefix).warning("SKIPPED") + " due to " + message);
                }

                // Abuse failureMessage, the field in the report which should contain the reason for skipping
                // Consider skipCode + I18N
                buildJob.setFailureMessage("Skipped due to " + message);
            }
        } catch (RunFailureException e) {
            buildJob.setResult(e.getType());
            buildJob.setFailureMessage(e.getMessage());

            if (!suppressSummaries) {
                getLog().info(logPrefix + e.getMessage());
                getLog().info(buffer().a(logPrefix).failure("FAILED").a(' ') + "("
                        + formatElapsedTime(buildJob.getTime()) + ")");
            }
        } catch (Exception | Error e) {
            // The report is written below while the exception is still propagating, so the result has to be set here.
            buildJob.setResult(BuildJob.Result.ERROR);
            buildJob.setFailureMessage(String.valueOf(e));

            getLog().error(buffer().a(logPrefix).failure("ERROR").a(' ') + "(" + formatElapsedTime(buildJob.getTime())
                    + ")");
            getLog().error("  " + e);
            throw e;
        } finally {
            deleteInterpolatedPomFile(interpolatedPomFile);
            writeBuildReport(buildJob);
        }
    }

    /**
     * Delete the interpolated pom file if it has been created before.
     *
     * @param interpolatedPomFile The interpolated pom file.
     */
    private void deleteInterpolatedPomFile(File interpolatedPomFile) {
        if (interpolatedPomFile != null && (filteredPomPrefix != null && !filteredPomPrefix.isEmpty())) {
            interpolatedPomFile.delete();
        }
    }

    /**
     * Determines whether selector conditions of the specified invoker properties match the current environment.
     *
     * @param invokerProperties The invoker properties to check, must not be <code>null</code>.
     * @return <code>0</code> if the job corresponding to the properties should be run, otherwise a bitwise value
     *         representing the reason why it should be skipped.
     */
    private int getSelection(InvokerProperties invokerProperties, CharSequence actualJreVersion) {
        return new Selector(actualMavenVersion, actualJreVersion.toString(), getToolchainPrivateManager())
                .getSelection(invokerProperties);
    }

    private ToolchainPrivateManager getToolchainPrivateManager() {
        return new ToolchainPrivateManager(toolchainManager, session);
    }

    /**
     * Writes the XML report for the specified build job unless report generation has been disabled.
     *
     * @param buildJob The build job whose report should be written, must not be <code>null</code>.
     * @throws org.apache.maven.plugin.MojoExecutionException If the report could not be written.
     */
    private void writeBuildReport(BuildJob buildJob) throws MojoExecutionException {
        if (disableReports) {
            return;
        }

        String safeFileName =
                buildJob.getProject().replace('/', '_').replace('\\', '_').replace(' ', '_');
        if (safeFileName.endsWith("_pom.xml")) {
            safeFileName = safeFileName.substring(0, safeFileName.length() - "_pom.xml".length());
        }

        File reportFile = new File(reportsDirectory, "BUILD-" + safeFileName + ".xml");
        try (OutputStream fos = Files.newOutputStream(reportFile.toPath());
                Writer osw = new OutputStreamWriter(fos, buildJob.getModelEncoding())) {
            BuildJobXpp3Writer writer = new BuildJobXpp3Writer();

            writer.write(osw, buildJob);
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to write build report " + reportFile, e);
        }

        if (writeJunitReport) {
            writeJunitReport(buildJob, safeFileName);
        }
    }

    void writeJunitReport(BuildJob buildJob, String safeFileName) throws MojoExecutionException {
        File reportFile = new File(reportsDirectory, "TEST-" + safeFileName + ".xml");
        Xpp3Dom testsuite = new Xpp3Dom("testsuite");
        testsuite.setAttribute("name", junitPackageName + "." + safeFileName);
        testsuite.setAttribute("time", Float.toString(buildJob.getTime()));
        if (buildJob.getStartTime() != null) {
            testsuite.setAttribute("timestamp", buildJob.getStartTime());
        }

        // set default value for required attributes
        testsuite.setAttribute("tests", "1");
        testsuite.setAttribute("errors", "0");
        testsuite.setAttribute("skipped", "0");
        testsuite.setAttribute("failures", "0");

        Xpp3Dom testcase = new Xpp3Dom("testcase");
        testsuite.addChild(testcase);
        switch (buildJob.getResult()) {
            case BuildJob.Result.SUCCESS:
                break;
            case BuildJob.Result.SKIPPED:
                testsuite.setAttribute("skipped", "1");
                // adding the failure element
                Xpp3Dom skipped = new Xpp3Dom("skipped");
                testcase.addChild(skipped);
                skipped.setValue(buildJob.getFailureMessage());
                break;
            case BuildJob.Result.ERROR:
                testsuite.setAttribute("errors", "1");
                break;
            default:
                testsuite.setAttribute("failures", "1");
                // adding the failure element
                Xpp3Dom failure = new Xpp3Dom("failure");
                testcase.addChild(failure);
                failure.setAttribute("message", buildJob.getFailureMessage());
        }
        testcase.setAttribute("classname", junitPackageName + "." + safeFileName);
        testcase.setAttribute("name", safeFileName);
        testcase.setAttribute("time", Float.toString(buildJob.getTime()));
        if (buildJob.getStartTime() != null) {
            testcase.setAttribute("timestamp", buildJob.getStartTime());
        }
        Xpp3Dom systemOut = new Xpp3Dom("system-out");
        testcase.addChild(systemOut);

        File buildLogFile = buildJob.getBuildlog() != null ? new File(buildJob.getBuildlog()) : null;

        if (buildLogFile != null && buildLogFile.exists()) {
            getLog().debug("fileLogger:" + buildLogFile);
            try {
                systemOut.setValue(FileUtils.fileRead(buildLogFile));
            } catch (IOException e) {
                throw new MojoExecutionException("Failed to read logfile " + buildLogFile, e);
            }
        } else {
            getLog().debug(safeFileName + "not exists buildLogFile = " + buildLogFile);
        }

        try (OutputStream fos = Files.newOutputStream(reportFile.toPath());
                Writer osw = new OutputStreamWriter(fos, buildJob.getModelEncoding())) {
            Xpp3DomWriter.write(osw, testsuite);
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to write JUnit build report " + reportFile, e);
        }
    }

    /**
     * Formats the specified elapsed time.
     *
     * @param time The eapsed time of the build.
     * @return The formatted time, never <code>null</code>.
     */
    private String formatElapsedTime(float time) {
        /*
         * Rationale: The idea is to always display four digits for visually consistent output
         * Important: Keep in sync with src/main/resources/invoker-report.properties
         */
        final MessageFormat elapsedTimeFormat = new MessageFormat(
                "{0,choice,0#0|0.0<{0,number,0.000}|10#{0,number,0.00}|100#{0,number,0.0}|1000#{0,number,0}} s",
                Locale.ROOT);
        return elapsedTimeFormat.format(new Object[] {time});
    }

    /**
     * Runs the specified project.
     *
     * @param basedir The base directory of the project, must not be <code>null</code>.
     * @param pomFile The (already interpolated) POM file, may be <code>null</code> for a POM-less Maven invocation.
     * @param settingsFile The (already interpolated) user settings file for the build, may be <code>null</code>. Will
     *            be merged with the settings file of the invoking Maven process.
     * @param invokerProperties The properties to use.
     * @param logger file logger to write execution build.log
     * @param buildJob The build job that collects the time spent in the hook scripts and in Maven, must not be
     *            <code>null</code>.
     * @return <code>true</code> if the project was launched or <code>false</code> if the selector script indicated that
     *         the project should be skipped.
     * @throws org.apache.maven.plugin.MojoExecutionException If the project could not be launched.
     * @throws RunFailureException If either a hook script or the build itself
     *             failed.
     */
    boolean runBuild(
            File basedir,
            File pomFile,
            File settingsFile,
            File actualJavaHome,
            InvokerProperties invokerProperties,
            FileLogger logger,
            BuildJob buildJob)
            throws MojoExecutionException, RunFailureException {
        if (getLog().isDebugEnabled() && !invokerProperties.getProperties().isEmpty()) {
            Properties props = invokerProperties.getProperties();
            getLog().debug("Using invoker properties:");
            for (String key : new TreeSet<>(props.stringPropertyNames())) {
                String value = props.getProperty(key);
                getLog().debug("  " + key + " = " + value);
            }
        }

        Map<String, Object> context = new LinkedHashMap<>();
        Properties scriptUserProperties = new Properties();
        context.put("userProperties", scriptUserProperties);
        Map<String, Object> variables = scriptJobVariables(basedir, logger);

        if (!runSelectorHook(basedir, context, variables, logger)) {
            return false;
        }

        try {
            runPreBuildHook(basedir, context, variables, logger, 0, buildJob);

            for (int invocationIndex = 1; ; invocationIndex++) {
                if (invocationIndex > 1 && !invokerProperties.isInvocationDefined(invocationIndex)) {
                    break;
                }

                runPreBuildHook(basedir, context, variables, logger, invocationIndex, buildJob);

                final InvocationRequest request = new DefaultInvocationRequest();

                request.setBatchMode(true);

                // values only from Mojo configurations
                request.setLocalRepositoryDirectory(localRepositoryPath);
                request.setShowErrors(showErrors);
                request.setShowVersion(showVersion);
                request.setJavaHome(actualJavaHome);
                request.setMavenHome(mavenHome);
                setupLoggerForBuildJob(logger, request);

                request.setBaseDirectory(basedir);
                request.setPomFile(pomFile);

                String customSettingsFile = invokerProperties.getSettingsFile(invocationIndex);
                if (customSettingsFile != null) {
                    File interpolateSettingsFile = interpolateSettings(new File(customSettingsFile));
                    File mergeSettingsFile = mergeSettings(interpolateSettingsFile);

                    request.setUserSettingsFile(mergeSettingsFile);
                } else {
                    request.setUserSettingsFile(settingsFile);
                }

                Properties userProperties =
                        getUserProperties(basedir, invokerProperties.getUserPropertiesFile(invocationIndex));
                addScriptUserProperties(userProperties, scriptUserProperties);
                request.setProperties(userProperties);

                // Isolate the forked build from the environment that is invoking this plugin: clear
                // MAVEN_ARGS so the outer run's -pl/-P/-D flags are not appended to the IT's command
                // line, and set MAVEN_SKIP_RC so ~/.mavenrc and /etc/mavenrc cannot override the
                // MAVEN_OPTS set below from invoker.mavenOpts. An IT can still opt out through the
                // environmentVariables mojo parameter or invoker.environmentVariables.*, applied next.
                request.addShellEnvironment("MAVEN_ARGS", "");
                request.addShellEnvironment("MAVEN_SKIP_RC", "1");

                invokerProperties.configureInvocation(request, invocationIndex);

                if (getLog().isDebugEnabled()) {
                    try {
                        getLog().debug("Using MAVEN_OPTS: " + request.getMavenOpts());
                        getLog().debug("Executing: " + new MavenCommandLineBuilder().build(request));
                    } catch (CommandLineConfigurationException e) {
                        getLog().debug("Failed to display command line: " + e.getMessage());
                    }
                }

                long mavenStart = System.nanoTime();
                try {
                    InvocationResult result;
                    try {
                        result = invoker.execute(request);
                    } finally {
                        buildJob.setMavenTime(addSecondsSince(buildJob.getMavenTime(), mavenStart));
                    }
                    verify(result, invocationIndex, invokerProperties, logger);
                } catch (final MavenInvocationException e) {
                    getLog().debug("Error invoking Maven: " + e.getMessage(), e);
                    throw new RunFailureException(
                            "Maven invocation failed. " + e.getMessage(), BuildJob.Result.FAILURE_BUILD);
                }
                runPostBuildHook(basedir, context, variables, logger, invocationIndex, buildJob);
            }
        } catch (Exception | Error e) {
            // the post-build hook runs after a failure, too, but its failure must not replace the first one
            try {
                runPostBuildHook(basedir, context, variables, logger, 0, buildJob);
            } catch (Exception | Error hookFailure) {
                e.addSuppressed(hookFailure);
                String message = "Post-build hook failed after an earlier failure, which is kept: " + hookFailure;
                getLog().debug(message);
                if (logger != null) {
                    logger.consumeLine(message);
                }
            }
            throw e;
        }
        runPostBuildHook(basedir, context, variables, logger, 0, buildJob);
        return true;
    }

    /**
     * Copies the user properties set by the scripts to the properties of the invocation. Scripts can put any object
     * into the properties, for example a Groovy GString, but the invoker accepts only Strings.
     */
    static void addScriptUserProperties(Properties userProperties, Properties scriptUserProperties) {
        scriptUserProperties.forEach((key, value) -> userProperties.put(String.valueOf(key), String.valueOf(value)));
    }

    int getParallelThreadsCount() {
        if (parallelThreads.endsWith("C")) {
            float parallelThreadsMultiple =
                    Float.parseFloat(parallelThreads.substring(0, parallelThreads.length() - 1));
            return (int) (parallelThreadsMultiple * Runtime.getRuntime().availableProcessors());
        } else {
            return Integer.parseInt(parallelThreads);
        }
    }

    /**
     * Creates the variables bound for each script run of one job attempt: the build log and the {@link ScriptJob}.
     */
    private Map<String, Object> scriptJobVariables(File basedir, FileLogger logger) {
        File buildLog = logger != null ? logger.getOutputFile().getAbsoluteFile() : null;
        ScriptJob job = new ScriptJob(
                basedir.toPath(),
                buildLog != null ? buildLog.toPath() : null,
                localRepositoryPath != null ? localRepositoryPath.toPath() : null,
                actualMavenVersion);
        Map<String, Object> variables = new HashMap<>();
        variables.put("buildLog", buildLog);
        variables.put("job", job);
        return Collections.unmodifiableMap(variables);
    }

    private boolean runSelectorHook(
            File basedir, Map<String, Object> context, Map<String, Object> variables, FileLogger logger)
            throws MojoExecutionException, RunFailureException {
        try {
            scriptRunner.run("selector script", basedir.toPath(), selectorScript, context, variables, logger);
        } catch (ScriptReturnException e) {
            return false;
        } catch (ScriptException e) {
            if (logger != null) {
                logger.consumeLine("Error executing selector script: " + e.getMessage());
            }
            throw new RunFailureException(BuildJob.Result.ERROR, e);
        } catch (IOException e) {
            throw new MojoExecutionException(e.getMessage(), e);
        }
        return true;
    }

    /**
     * Adds the time elapsed since the given {@link System#nanoTime()} value to a time in seconds, rounded to
     * milliseconds like the total time of a job.
     */
    private static float addSecondsSince(float seconds, long startNanos) {
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        return Math.round(seconds * ONE_SECOND + elapsedMillis) / ONE_SECOND;
    }

    private void runPreBuildHook(
            File basedir,
            Map<String, Object> context,
            Map<String, Object> variables,
            FileLogger logger,
            int invocationIndex,
            BuildJob buildJob)
            throws MojoExecutionException, RunFailureException {
        long start = System.nanoTime();
        try {
            String hookName = invocationIndex > 0 ? preBuildHookScript + "." + invocationIndex : preBuildHookScript;
            scriptRunner.run("pre-build script", basedir.toPath(), hookName, context, variables, logger);
        } catch (ScriptException e) {
            if (logger != null) {
                logger.consumeLine("Error executing pre-build hook: " + e.getMessage());
            }
            throw new RunFailureException(BuildJob.Result.FAILURE_PRE_HOOK, e);
        } catch (IOException e) {
            throw new MojoExecutionException(e.getMessage(), e);
        } finally {
            buildJob.setPreBuildHookTime(addSecondsSince(buildJob.getPreBuildHookTime(), start));
        }
    }

    private void runPostBuildHook(
            File basedir,
            Map<String, Object> context,
            Map<String, Object> variables,
            FileLogger logger,
            int invocationIndex,
            BuildJob buildJob)
            throws MojoExecutionException, RunFailureException {
        long start = System.nanoTime();
        try {
            String hookName = invocationIndex > 0 ? postBuildHookScript + "." + invocationIndex : postBuildHookScript;
            scriptRunner.run("post-build script", basedir.toPath(), hookName, context, variables, logger);
        } catch (IOException e) {
            throw new MojoExecutionException(e.getMessage(), e);
        } catch (ScriptException e) {
            if (logger != null) {
                logger.consumeLine("Error executing post-build hook: " + e.getMessage());
            }
            throw new RunFailureException(e.getMessage(), BuildJob.Result.FAILURE_POST_HOOK, e);
        } finally {
            buildJob.setPostBuildHookTime(addSecondsSince(buildJob.getPostBuildHookTime(), start));
        }
    }

    private void setupLoggerForBuildJob(final FileLogger logger, final InvocationRequest request) {
        if (logger != null) {
            request.setErrorHandler(logger);
            request.setOutputHandler(logger);
        }
    }

    /**
     * Initializes the build logger for the specified project. This will write the logging information into
     * {@code build.log}.
     *
     * @param basedir The base directory of the project, must not be <code>null</code>.
     * @param executionCount current execution count of the build job, used to determine whether to append to or create a new log file
     * @param logPrefix prefix prepended to every line mirrored to the mojo logger, never affects the content
     *            written to {@code build.log}.
     * @return The build logger or <code>null</code> if logging has been disabled.
     * @throws org.apache.maven.plugin.MojoExecutionException If the log file could not be created.
     */
    FileLogger setupBuildLogFile(File basedir, int executionCount, String logPrefix) throws MojoExecutionException {
        FileLogger logger = null;

        if (!noLog) {
            Path projectLogDirectory;
            if (logDirectory == null) {
                projectLogDirectory = basedir.toPath();
            } else if (cloneProjectsTo != null) {
                projectLogDirectory =
                        logDirectory.toPath().resolve(cloneProjectsTo.toPath().relativize(basedir.toPath()));
            } else {
                projectLogDirectory =
                        logDirectory.toPath().resolve(projectsDirectory.toPath().relativize(basedir.toPath()));
            }

            Log streamLogger = streamLogs ? getLog() : null;
            Path logPath = projectLogDirectory.resolve("build.log");

            try {
                if (executionCount > 1 && Files.exists(logPath)) {
                    // next execution, rename log file from build.log to build-<executionCount -1 >.log
                    // we preserve log from previous execution, and start with new log file for current execution
                    // each execution should have new log file as many assertions check string presence in log file, a
                    // nd if we keep appending to same log file, it will be hard to determine which log entry belongs to
                    // which execution
                    Path logFileBackup =
                            logPath.getParent().resolve(logPath.getFileName().toString() + "." + (executionCount - 1));
                    getLog().debug("Renaming existing log file " + logPath + " to " + logFileBackup);
                    Files.move(logPath, logFileBackup, StandardCopyOption.REPLACE_EXISTING);
                }
                logger = new FileLogger(logPath.toFile(), streamLogger, logPrefix);
                getLog().debug("New build log initialized: " + logPath);
            } catch (IOException e) {
                throw new MojoExecutionException("Error initializing build logfile in: " + projectLogDirectory, e);
            }
        }

        return logger;
    }

    /**
     * Gets the system properties to use for the specified project.
     *
     * @param basedir The base directory of the project, must not be <code>null</code>.
     * @param filename The filename to the properties file to load, may be <code>null</code> to use the default path
     *            given by {@link #testPropertiesFile}.
     * @return The system properties to use, may be empty but never <code>null</code>.
     * @throws org.apache.maven.plugin.MojoExecutionException If the properties file exists but could not be read.
     */
    private Properties getUserProperties(final File basedir, final String filename) throws MojoExecutionException {
        Properties collectedTestProperties = new Properties();

        if (properties != null) {
            // MINVOKER-118: property can have empty value, which is not accepted by collectedTestProperties
            for (Map.Entry<String, String> entry : properties.entrySet()) {
                if (entry.getValue() != null) {
                    collectedTestProperties.put(entry.getKey(), entry.getValue());
                }
            }
        }

        File propertiesFile = null;
        if (filename != null) {
            propertiesFile = new File(basedir, filename);
        }

        if (propertiesFile != null && propertiesFile.isFile()) {

            try (InputStream fin = Files.newInputStream(propertiesFile.toPath())) {
                Properties loadedProperties = new Properties();
                loadedProperties.load(fin);
                collectedTestProperties.putAll(loadedProperties);
            } catch (IOException e) {
                throw new MojoExecutionException("Error reading user properties from " + propertiesFile);
            }
        }

        // invoker:install writes the IT local repository in the flat layout; make the forked build read it the same
        // way, whatever split configuration the outer build or the (merged) settings carry (MINVOKER-377). A user
        // property outranks system properties and settings profile properties in the resolver configuration.
        collectedTestProperties.putIfAbsent(SPLIT_LOCAL_REPOSITORY_PROPERTY, "false");

        return collectedTestProperties;
    }

    /**
     * Verifies the invocation result.
     *
     * @param result The invocation result to check, must not be <code>null</code>.
     * @param invocationIndex The index of the invocation for which to check the exit code, must not be negative.
     * @param invokerProperties The invoker properties used to check the exit code, must not be <code>null</code>.
     * @param logger The build logger, may be <code>null</code> if logging is disabled.
     */
    private void verify(
            InvocationResult result, int invocationIndex, InvokerProperties invokerProperties, FileLogger logger)
            throws RunFailureException {
        if (result.getExecutionException() != null) {
            throw new RunFailureException(
                    "The Maven invocation failed. "
                            + result.getExecutionException().getMessage(),
                    BuildJob.Result.ERROR);
        } else if (!invokerProperties.isExpectedResult(result.getExitCode(), invocationIndex)) {
            StringBuilder buffer = new StringBuilder(256);
            buffer.append("The build exited with code ")
                    .append(result.getExitCode())
                    .append(". ");
            if (logger != null) {
                buffer.append("See ");
                buffer.append(logger.getOutputFile().getAbsolutePath());
                buffer.append(" for details.");
            } else {
                buffer.append("See console output for details.");
            }
            throw new RunFailureException(buffer.toString(), BuildJob.Result.FAILURE_BUILD);
        }
    }

    private List<String> calculateIncludes() {
        if (invokerTest != null) {
            String[] testRegexes = invokerTest.split(",+");
            return Arrays.stream(testRegexes)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .filter(s -> !s.startsWith("!"))
                    .collect(Collectors.toList());
        } else {
            Set<String> uniqueIncludes = new HashSet<>();
            uniqueIncludes.addAll(pomIncludes);
            uniqueIncludes.addAll(setupIncludes);
            return new ArrayList<>(uniqueIncludes);
        }
    }

    private List<String> calculateExcludes() throws IOException {
        List<String> excludes;

        if (invokerTest != null) {
            String[] testRegexes = invokerTest.split(",+");
            excludes = Arrays.stream(testRegexes)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .filter(s -> s.startsWith("!"))
                    .map(s -> s.substring(1))
                    .collect(Collectors.toList());
        } else {
            excludes = pomExcludes != null ? new ArrayList<>(pomExcludes) : new ArrayList<>();
        }

        if (this.settingsFile != null) {
            String exclude = relativizePath(this.settingsFile, projectsDirectory.getCanonicalPath());
            if (exclude != null) {
                excludes.add(exclude.replace('\\', '/'));
                getLog().debug("Automatically excluded " + exclude + " from project scanning");
            }
        }
        return excludes;
    }

    /**
     * Gets the build jobs that should be processed. Note that the order of the returned build jobs is significant.
     *
     * @return The build jobs to process, may be empty but never <code>null</code>.
     * @throws java.io.IOException If the projects directory could not be scanned.
     */
    List<BuildJob> getBuildJobs() throws IOException, MojoExecutionException {

        List<String> includes = calculateIncludes();
        List<String> excludes = calculateExcludes();
        List<BuildJob> buildJobsAll = scanProjectsDirectory(includes, excludes);
        List<BuildJob> buildJobsSetup = scanProjectsDirectory(setupIncludes, excludes);

        List<String> setupProjects =
                buildJobsSetup.stream().map(BuildJob::getProject).collect(Collectors.toList());

        for (BuildJob job : buildJobsAll) {
            if (setupProjects.contains(job.getProject())) {
                job.setType(BuildJob.Type.SETUP);
            }
            InvokerProperties invokerProperties =
                    getInvokerProperties(new File(projectsDirectory, job.getProject()).getParentFile(), null);
            job.setOrdinal(invokerProperties.getOrdinal());
        }

        relativizeProjectPaths(buildJobsAll);

        return buildJobsAll;
    }

    /**
     * Scans the projects directory for projects to build. Both (POM) files and mere directories will be matched by the
     * scanner patterns. If the patterns match a directory which contains a file named "pom.xml", the results will
     * include the path to this file rather than the directory path in order to avoid duplicate invocations of the same
     * project.
     *
     * @param includes The include patterns for the scanner, may be <code>null</code>.
     * @param excludes The exclude patterns for the scanner, may be <code>null</code> to exclude nothing.
     * @return The build jobs matching the patterns, never <code>null</code>.
     * @throws java.io.IOException If the project directory could not be scanned.
     */
    private List<BuildJob> scanProjectsDirectory(List<String> includes, List<String> excludes) throws IOException {
        if (!projectsDirectory.isDirectory()) {
            return Collections.emptyList();
        }

        DirectoryScanner scanner = new DirectoryScanner();
        scanner.setBasedir(projectsDirectory.getCanonicalFile());
        scanner.setFollowSymlinks(false);
        if (includes != null) {
            scanner.setIncludes(includes.toArray(new String[0]));
        }
        if (excludes != null) {
            if ((includes == null || includes.isEmpty()) && !excludes.isEmpty()) {
                scanner.setIncludes(new String[] {"*"});
            }
            scanner.setExcludes(excludes.toArray(new String[0]));
        }
        scanner.addDefaultExcludes();
        scanner.scan();

        Map<String, BuildJob> matches = new LinkedHashMap<>();

        for (String includedFile : scanner.getIncludedFiles()) {
            matches.put(includedFile, new BuildJob(includedFile));
        }

        for (String includedDir : scanner.getIncludedDirectories()) {
            String includedFile = includedDir + File.separatorChar + "pom.xml";
            if (new File(scanner.getBasedir(), includedFile).isFile()) {
                matches.put(includedFile, new BuildJob(includedFile));
            } else {
                matches.put(includedDir, new BuildJob(includedDir));
            }
        }

        return new ArrayList<>(matches.values());
    }

    /**
     * Relativizes the project paths of the specified build jobs against the directory specified by
     * {@link #projectsDirectory} (if possible). If a project path does not denote a sub path of the projects directory,
     * it is returned as is.
     *
     * @param buildJobs The build jobs whose project paths should be relativized, must not be <code>null</code> nor
     *            contain <code>null</code> elements.
     * @throws java.io.IOException If any path could not be relativized.
     */
    private void relativizeProjectPaths(List<BuildJob> buildJobs) throws IOException {
        String projectsDirPath = projectsDirectory.getCanonicalPath();

        for (BuildJob buildJob : buildJobs) {
            String projectPath = buildJob.getProject();

            File file = new File(projectPath);

            if (!file.isAbsolute()) {
                file = new File(projectsDirectory, projectPath);
            }

            String relativizedPath = relativizePath(file, projectsDirPath);

            if (relativizedPath == null) {
                relativizedPath = projectPath;
            }

            buildJob.setProject(relativizedPath);
        }
    }

    /**
     * Relativizes the specified path against the given base directory. Besides relativization, the returned path will
     * also be normalized, e.g. directory references like ".." will be removed.
     *
     * @param path The path to relativize, must not be <code>null</code>.
     * @param basedir The (canonical path of the) base directory to relativize against, must not be <code>null</code>.
     * @return The relative path in normal form or <code>null</code> if the input path does not denote a sub path of the
     *         base directory.
     * @throws java.io.IOException If the path could not be relativized.
     */
    private String relativizePath(File path, String basedir) throws IOException {
        String relativizedPath = path.getCanonicalPath();

        if (relativizedPath.startsWith(basedir)) {
            relativizedPath = relativizedPath.substring(basedir.length());
            if (relativizedPath.startsWith(File.separator)) {
                relativizedPath = relativizedPath.substring(File.separator.length());
            }

            return relativizedPath;
        } else {
            return null;
        }
    }

    /**
     * Returns the map-based value source used to interpolate POMs and other stuff.
     *
     * @param escapeXml {@code true}, to escape any XML special characters in the property values; {@code false}, to not
     * escape any property values.
     *
     * @return The map-based value source for interpolation, never <code>null</code>.
     */
    private Map<String, Object> getInterpolationValueSource(final boolean escapeXml) {
        Map<String, Object> props = new HashMap<>();

        if (filterProperties != null) {
            props.putAll(filterProperties);
        }
        props.put("basedir", this.project.getBasedir().getAbsolutePath());
        props.put("baseurl", toUrl(this.project.getBasedir().getAbsolutePath()));
        if (settings.getLocalRepository() != null) {
            props.put("localRepository", settings.getLocalRepository());
            props.put("localRepositoryUrl", toUrl(settings.getLocalRepository()));
        }

        return new CompositeMap(this.project, props, escapeXml);
    }

    /**
     * Converts the specified filesystem path to a URL. The resulting URL has no trailing slash regardless whether the
     * path denotes a file or a directory.
     *
     * @param filename The filesystem path to convert, must not be <code>null</code>.
     * @return The <code>file:</code> URL for the specified path, never <code>null</code>.
     */
    private static String toUrl(String filename) {
        /*
         * NOTE: Maven fails to properly handle percent-encoded "file:" URLs (WAGON-111) so don't use File.toURI() here
         * as-is but use the decoded path component in the URL.
         */
        String url = "file://" + new File(filename).toURI().getPath();
        if (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    /**
     * Interpolates the specified POM/settings file to a temporary file. The destination file may be same as the input
     * file, i.e. interpolation can be performed in-place.
     * <p>
     * <b>Note:</b>This methods expects the file to be a XML file and applies special XML escaping during interpolation.
     * </p>
     *
     * @param originalFile The XML file to interpolate, must not be <code>null</code>.
     * @param interpolatedFile The target file to write the interpolated contents of the original file to, must not be
     * <code>null</code>.
     *
     * @throws org.apache.maven.plugin.MojoExecutionException If the target file could not be created.
     */
    void buildInterpolatedFile(File originalFile, File interpolatedFile) throws MojoExecutionException {
        getLog().debug("Interpolate " + originalFile.getPath() + " to " + interpolatedFile.getPath());

        try {
            String xml;

            Map<String, Object> composite = getInterpolationValueSource(true);

            // interpolation with token @...@
            try (Reader reader =
                    new InterpolationFilterReader(new XmlStreamReader(originalFile), composite, "@", "@")) {
                xml = IOUtil.toString(reader);
            }

            try (Writer writer = new XmlStreamWriter(interpolatedFile)) {
                interpolatedFile.getParentFile().mkdirs();
                writer.write(xml);
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Failed to interpolate file " + originalFile.getPath(), e);
        }
    }

    /**
     * Gets the (interpolated) invoker properties for an integration test.
     *
     * @param projectDirectory The base directory of the IT project, must not be <code>null</code>.
     * @return The invoker properties, may be empty but never <code>null</code>.
     * @throws org.apache.maven.plugin.MojoExecutionException If an I/O error occurred during reading the properties.
     */
    private InvokerProperties getInvokerProperties(final File projectDirectory, Properties globalInvokerProperties)
            throws MojoExecutionException {
        File propertiesFile = new File(projectDirectory, invokerPropertiesFile);
        Properties props = loadInvokerProperties(propertiesFile, globalInvokerProperties);

        Interpolator interpolator = new RegexBasedInterpolator();
        interpolator.addValueSource(new MapBasedValueSource(getInterpolationValueSource(false)));
        // CHECKSTYLE_OFF: LineLength
        for (String key : props.stringPropertyNames()) {
            String value = props.getProperty(key);
            try {
                value = interpolator.interpolate(value, "");
            } catch (InterpolationException e) {
                throw new MojoExecutionException("Failed to interpolate invoker properties: " + propertiesFile, e);
            }
            props.setProperty(key, value);
        }

        InvokerProperties invokerProperties = new InvokerProperties(props);

        // set default value for Invoker - it will be used if not present in properties
        invokerProperties.setDefaultDebug(debug);
        invokerProperties.setDefaultQuiet(quiet);
        invokerProperties.setDefaultGoals(goals);
        invokerProperties.setDefaultProfiles(profiles);
        invokerProperties.setDefaultMavenExecutable(mavenExecutable);
        invokerProperties.setDefaultMavenOpts(interpolatorUtils.interpolateAtPattern(mavenOpts));
        invokerProperties.setDefaultTimeoutInSeconds(timeoutInSeconds);
        invokerProperties.setDefaultEnvironmentVariables(environmentVariables);
        invokerProperties.setDefaultUpdateSnapshots(updateSnapshots);
        invokerProperties.setDefaultUserPropertiesFiles(testPropertiesFile);
        invokerProperties.setDefaultLightweightForkedJvm(lightweightForkedJvm);

        return invokerProperties;
    }

    private static Properties loadInvokerProperties(File propertiesFile, Properties defaults)
            throws MojoExecutionException {
        Properties props = new Properties(defaults);
        if (propertiesFile.isFile()) {
            try (InputStream in = Files.newInputStream(propertiesFile.toPath())) {
                props.load(in);
            } catch (IOException e) {
                throw new MojoExecutionException("Failed to read invoker properties: " + propertiesFile, e);
            }
        }
        return props;
    }

    /**
     * Warns about keys that the plugin ignores in the invoker properties of the given jobs and of the folders above
     * them, once for each file.
     */
    private void warnAboutUnsupportedInvokerProperties(List<BuildJob> buildJobs) throws MojoExecutionException {
        Set<File> folders = new TreeSet<>();
        folders.add(projectsDirectory);
        for (BuildJob buildJob : buildJobs) {
            File folder = new File(projectsDirectory, buildJob.getProject());
            while (folders.add(folder)) {
                folder = folder.getParentFile();
            }
        }

        for (File folder : folders) {
            File propertiesFile = new File(folder, invokerPropertiesFile);
            Set<String> keys = new InvokerProperties(loadInvokerProperties(propertiesFile, null)).getUnsupportedKeys();
            if (!keys.isEmpty()) {
                getLog().warn("Ignoring unsupported keys in " + propertiesFile + ": " + String.join(", ", keys));
            }
        }
    }

    static class ToolchainPrivateManager {
        private final ToolchainManager manager;
        private final MavenSession session;

        ToolchainPrivateManager(ToolchainManager manager, MavenSession session) {
            this.manager = manager;
            this.session = session;
        }

        boolean isToolchains(String type, Map<String, String> requirements) {
            return !manager.getToolchains(session, type, requirements).isEmpty();
        }
    }
}
