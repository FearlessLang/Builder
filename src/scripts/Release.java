// from Builder/src, on macOS: java -ea --module-path ../../Commons/Commons.jar --add-modules Commons scripts/Release.java
package scripts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import tools.Fs;

/// Builds out/fearless_mac.pkg from the commits that the repositories are at, and writes release.txt:
/// the date, that is the name of the release, then the SHA-256 of fearless_mac.pkg, then the commit of each repository.
/// The next steps: publish fearless_mac.pkg in the fork, in a release called mac_(date); merge release.txt.
/// The workflow release.yml then builds the files of the other systems from the same commits, and publishes the release in place of the one before.
public final class Release{
  public static void main(String[] args) throws IOException, InterruptedException, NoSuchAlgorithmException{
    assert Fs.isMac();
    var file= Path.of("..", "release.txt");
    Fs.writeUtf8(file, DateTimeFormatter.ofPattern("yyyy_MM_dd_HHmm").withZone(ZoneOffset.UTC).format(Instant.now())+"\n");
    DeployManager.main(args);
    var pkg= DeployManager.repositories.resolve("out").resolve("fearless_mac.pkg");
    Fs.move(DeployManager.out.resolve(DeployManager.name+".pkg"), pkg);
    var sum= HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(pkg)));
    var commits= Stream.of("Commons", "Frontend", "Coordinator", "StandardLibrary", "Manager", "ManagerGui").map(r -> r+" "+commit(r)+"\n").collect(Collectors.joining());
    Fs.writeUtf8(file, Fs.readUtf8(file)+sum+"\n"+commits);
  }
  static String commit(String repository){
    var folder= DeployManager.repositories.resolve(repository).toString();
    var changed= git(folder, "status", "--porcelain");
    assert changed.isEmpty(): folder+"\n"+changed;
    return git(folder, "rev-parse", "HEAD");
  }
  static String git(String folder, String... args){
    return new String(Fs.of(() -> Fs.processBuilder(Stream.concat(Stream.of("git", "-C", folder), Stream.of(args)).toList()).start().getInputStream().readAllBytes()), StandardCharsets.UTF_8).strip();
  }
}
