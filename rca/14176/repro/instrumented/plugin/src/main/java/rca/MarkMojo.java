package rca;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.*;

/** Stands in for a class instrumenter: writes the mode it ran with to target/mode.txt. */
@Mojo(name = "mark", defaultPhase = LifecyclePhase.PROCESS_CLASSES, threadSafe = true)
public class MarkMojo extends AbstractMojo {
    @Parameter(defaultValue = "plain")
    private String mode;

    @Parameter(defaultValue = "${project.build.directory}", readonly = true)
    private File target;

    @Override
    public void execute() throws MojoExecutionException {
        try {
            Files.createDirectories(target.toPath());
            Files.writeString(target.toPath().resolve("mode.txt"), mode);
            getLog().info("MARK " + mode);
        } catch (IOException e) {
            throw new MojoExecutionException(e);
        }
    }
}
