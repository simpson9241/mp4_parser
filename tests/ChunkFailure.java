import java.nio.file.Files;
import java.nio.file.Path;

public class ChunkFailure {
    public static void main(String[] args) throws Exception {
        Path sample = Path.of(args[0]);
        for (int i = 0; i < 30; i++) {
            try {
                main.Main.main(args);
                throw new AssertionError("Expected an invalid sample size");
            } catch (NegativeArraySizeException expected) {
                // On Windows an open FileInputStream prevents renaming the file.
                Path moved = Files.move(sample, sample.resolveSibling("moved.mp4"));
                Files.move(moved, sample);
            }
        }
    }
}
