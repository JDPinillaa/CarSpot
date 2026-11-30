package autonoma.models.fisica;

/** Fuerza de frenado que cada eje puede entregar en un instante, en newtons. */
public record RepartoFrenado(double fuerzaDelanteraN, double fuerzaTraseraN) {

    public RepartoFrenado {
        if (!Double.isFinite(fuerzaDelanteraN) || !Double.isFinite(fuerzaTraseraN)
                || fuerzaDelanteraN < 0 || fuerzaTraseraN < 0) {
            throw new IllegalArgumentException("Las fuerzas de frenado por eje deben ser positivas y finitas.");
        }
    }

    public double fuerzaTotalN() {
        return fuerzaDelanteraN + fuerzaTraseraN;
    }
}
