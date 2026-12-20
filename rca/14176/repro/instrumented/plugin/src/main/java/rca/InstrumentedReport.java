package rca;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;

import org.apache.maven.plugins.annotations.*;
import org.apache.maven.reporting.AbstractMavenReport;
import org.apache.maven.reporting.MavenReportException;

/** Report that prints the mode of the classes it sees. */
@Mojo(name = "instrumented", threadSafe = true)
@Execute(phase = LifecyclePhase.TEST, lifecycle = "instr")
public class InstrumentedReport extends AbstractMavenReport {
    @Parameter(defaultValue = "${project.build.directory}", readonly = true)
    private File target;

    @Override
    protected void executeReport(Locale locale) throws MavenReportException {
        try {
            getLog().info("REPORT instrumented sees " + Files.readString(target.toPath().resolve("mode.txt")));
        } catch (IOException e) {
            throw new MavenReportException("no mode.txt", e);
        }
        getSink().text("instrumented");
    }

    @Override
    public String getOutputName() {
        return "instrumented";
    }

    @Override
    public String getName(Locale locale) {
        return "instrumented";
    }

    @Override
    public String getDescription(Locale locale) {
        return "instrumented";
    }
}
