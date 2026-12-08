import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtLoggingLevel;
import ai.onnxruntime.OrtSession;

/** Saves models as ONNX Runtime optimises them on this machine (ALL_OPT, as Booklark opens them): pairs of model and copy. */
public class Optimize {
    public static void main(String[] args) throws Exception {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        env.setTelemetry(false);
        for (int i = 0; i + 1 < args.length; i += 2) {
            try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
                o.setIntraOpNumThreads(2);
                o.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR);
                o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
                o.setOptimizedModelFilePath(args[i + 1]);
                try (OrtSession s = env.createSession(args[i], o)) {
                    System.err.println("optimised " + args[i]);
                }
            }
        }
    }
}
