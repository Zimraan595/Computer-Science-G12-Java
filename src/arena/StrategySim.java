package arena;

/**
 * Deprecated. The real simulation harness is Tourney (WEAK/CLASS/STRONG/MIRROR
 * fields, competent opponent archetypes, timing + diagnostics). This shim only
 * forwards, so an old `arena.StrategySim` habit still lands in the right place.
 *
 *   java -cp out/arena arena.Tourney 2000 submit
 */
public class StrategySim {
    public static void main(String[] args) {
        System.out.println("StrategySim is deprecated -> forwarding to Tourney (the real harness).");
        Tourney.main(args.length == 0 ? new String[]{"2000", "submit"} : args);
    }
}
