// from Builder/src: java -ea --module-path ../../Commons/Commons.jar --add-modules Commons scripts/TestManager.java
package scripts;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import tools.Fs;
import utils.Join;
import utils.Push;

/// Runs the tests of the three programs of the Manager repository: fearless_message with cargo, then fearless_manager and fearless_on_click with JUnit.
/// The tests of fearless_on_click, and one test of fearless_manager, change which program the desk opens for extensions that only those tests use.
public final class TestManager{
  static final Path manager= DeployManager.repositories.resolve("Manager");
  static final Path testJars= DeployManager.repositories.resolve("Coordinator").resolve("testJars");
  public static void main(String[] args) throws IOException, InterruptedException{
    assert args.length == 0;
    assert Path.of("").toAbsolutePath().endsWith(Path.of("Builder", "src"));
    Fs.rmTree(DeployManager.mods);
    DeployManager.modules();
    var message= manager.resolve("fearless_message");
    DeployManager.run(message, "cargo", "test", "--release");
    DeployManager.run(message, "cargo", "build", "--release");
    test("fearless_manager", "-DfearlessMessage="+message.resolve("target").resolve("release").resolve("fearlessMessage"+DeployManager.exe));
    test("fearless_on_click");
    Fs.rmTree(DeployManager.mods);
  }
  static void test(String project, String... jvmArgs) throws IOException, InterruptedException{
    var classes= DeployManager.out.resolve("_test_classes");
    Fs.cleanDir(classes);
    var jars= Stream.of(DeployManager.mods, testJars).flatMap(d -> Fs.walk(d, s -> s.filter(p -> p.toString().endsWith(".jar")).map(Path::toString).toList()).stream());
    var libraries= Join.of(jars, "", File.pathSeparator, "");
    var sources= Fs.walk(manager.resolve(project).resolve("test"), s -> s.filter(p -> p.toString().endsWith(".java")).map(Path::toString).toList());
    Fs.runTool("javac", Push.<String>of(List.of("-encoding", "UTF-8", "-d", classes.toString(), "-cp", libraries), sources));
    var command= new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java"+DeployManager.exe).toString(), "-ea", "--enable-native-access=ALL-UNNAMED"));
    command.addAll(List.of(jvmArgs));
    command.addAll(List.of("-cp", classes+File.pathSeparator+libraries, "org.junit.platform.console.ConsoleLauncher", "execute",
      "--scan-class-path", classes.toString(), "--details=tree", "--disable-ansi-colors", "--fail-if-no-tests"));
    DeployManager.run(manager.resolve(project), command.toArray(String[]::new));
    Fs.rmTree(classes);
  }
}
