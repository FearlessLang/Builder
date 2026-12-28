// from Builder/src: java -ea --module-path ../../Commons/Commons.jar --add-modules Commons scripts/TestManager.java
package scripts;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import tools.Fs;
import tools.JavaTool;
import utils.Join;
import utils.Push;

/// Runs the tests of the two programs of the Manager repository: fearless_message with cargo, then fearless_manager with JUnit.
public final class TestManager{
  static final Path manager= DeployManager.repositories.resolve("Manager");
  public static void main(String[] args) throws IOException, InterruptedException{
    assert args.length == 0;
    assert Path.of("").toAbsolutePath().endsWith(Path.of("Builder", "src"));
    Fs.rmTree(DeployManager.mods);
    DeployManager.modules();
    Fs.copyTreeFlat(DeployManager.repositories.resolve("Coordinator").resolve("testJars"), DeployManager.mods);
    var message= manager.resolve("fearless_message");
    DeployManager.run(message, "cargo", "test", "--release");
    var classes= DeployManager.out.resolve("_test_classes");
    Fs.cleanDir(classes);
    var jars= Fs.walk(DeployManager.mods, s -> s.filter(p -> p.toString().endsWith(".jar")).map(Path::toString).toList());
    var sources= Fs.walk(manager.resolve("fearless_manager").resolve("test"), s -> s.filter(p -> p.toString().endsWith(".java")).map(Path::toString).toList());
    Fs.runTool("javac", Push.<String>of(List.of("-encoding", "UTF-8", "-d", classes.toString(), "-cp", Join.of(jars, "", File.pathSeparator, "")), sources));
    JavaTool.runMain(List.of("--enable-native-access=ALL-UNNAMED", "-DfearlessMessage="+message.resolve("target").resolve("release").resolve("fearlessMessage"+DeployManager.exe)), classes, DeployManager.mods,
      "org.junit.platform.console.ConsoleLauncher", "execute", "--scan-class-path", classes.toString(), "--details=tree", "--disable-ansi-colors", "--fail-if-no-tests");
    Fs.rmTree(classes);
    Fs.rmTree(DeployManager.mods);
  }
}
