package autonoma.models.fisica;

/**
 * Límites longitudinales por agarre, transferencia de carga y frenado por eje.
 *
 * <p>La tracción se limita con el reparto estático de peso y la transferencia de
 * carga al acelerar. El frenado reparte la demanda entre los ejes en proporción a
 * la carga dinámica de cada uno y recorta cada eje a su límite de agarre, de modo
 * que ningún eje puede pedir más fuerza que {@code mu · Fz}.</p>
 */
public final class ModeloAdherenciaLongitudinal {
    private static final double GRAVEDAD = 9.80665;
    // Iteraciones del punto fijo entre carga dinámica y fuerza de frenado.
    private static final int ITERACIONES_PUNTO_FIJO = 10;
    // Tolerancia de convergencia del punto fijo, en m/s².
    private static final double TOLERANCIA_DESACELERACION = 1e-6;

    private final double masaKg;
    private final double coeficienteAdherencia;
    private final double fraccionPesoDelantero;
    private final double alturaCentroGravedadM;
    private final double batallaM;
    private final double coeficienteFrenadoDelantero;
    private final double coeficienteFrenadoTrasero;
    private final TipoTraccion tipoTraccion;

    public ModeloAdherenciaLongitudinal(double masaKg, double coeficienteAdherencia,
            double fraccionPesoDelantero, double alturaCentroGravedadM, double batallaM,
            double coeficienteFrenado) {
        this(masaKg, coeficienteAdherencia, fraccionPesoDelantero, alturaCentroGravedadM,
                batallaM, coeficienteFrenado, TipoTraccion.DELANTERA);
    }

    public ModeloAdherenciaLongitudinal(double masaKg, double coeficienteAdherencia,
            double fraccionPesoDelantero, double alturaCentroGravedadM, double batallaM,
            double coeficienteFrenado, TipoTraccion tipoTraccion) {
        this(masaKg, coeficienteAdherencia, fraccionPesoDelantero, alturaCentroGravedadM,
                batallaM, coeficienteFrenado, coeficienteFrenado, tipoTraccion);
    }

    public ModeloAdherenciaLongitudinal(double masaKg, double coeficienteAdherencia,
            double fraccionPesoDelantero, double alturaCentroGravedadM, double batallaM,
            double coeficienteFrenadoDelantero, double coeficienteFrenadoTrasero,
            TipoTraccion tipoTraccion) {
        if (!Double.isFinite(masaKg) || !Double.isFinite(coeficienteAdherencia)
                || !Double.isFinite(fraccionPesoDelantero) || !Double.isFinite(alturaCentroGravedadM)
                || !Double.isFinite(batallaM) || !Double.isFinite(coeficienteFrenadoDelantero)
                || !Double.isFinite(coeficienteFrenadoTrasero)
                || masaKg <= 0 || coeficienteAdherencia <= 0
                || fraccionPesoDelantero <= 0 || fraccionPesoDelantero >= 1
                || alturaCentroGravedadM <= 0 || batallaM <= 0
                || coeficienteFrenadoDelantero <= 0 || coeficienteFrenadoTrasero <= 0
                || tipoTraccion == null) {
            throw new IllegalArgumentException("Los parámetros de adherencia y frenado deben ser válidos.");
        }
        this.masaKg = masaKg;
        this.coeficienteAdherencia = coeficienteAdherencia;
        this.fraccionPesoDelantero = fraccionPesoDelantero;
        this.alturaCentroGravedadM = alturaCentroGravedadM;
        this.batallaM = batallaM;
        this.coeficienteFrenadoDelantero = coeficienteFrenadoDelantero;
        this.coeficienteFrenadoTrasero = coeficienteFrenadoTrasero;
        this.tipoTraccion = tipoTraccion;
    }

    public double limitarFuerzaTraccionN(double fuerzaRequeridaN) {
        double relacionAlturaBatalla = alturaCentroGravedadM / batallaM;
        double factorCargaMotriz = switch (tipoTraccion) {
            case DELANTERA -> coeficienteAdherencia * fraccionPesoDelantero
                    / (1.0 + coeficienteAdherencia * relacionAlturaBatalla);
            case TRASERA -> {
                double denominador = 1.0 - coeficienteAdherencia * relacionAlturaBatalla;
                yield denominador <= 0.05 ? coeficienteAdherencia
                        : coeficienteAdherencia * (1.0 - fraccionPesoDelantero) / denominador;
            }
            case INTEGRAL -> coeficienteAdherencia;
        };
        double fuerzaMaximaN = masaKg * GRAVEDAD * factorCargaMotriz;
        return Math.min(fuerzaRequeridaN, fuerzaMaximaN);
    }

    /** Fuerza total de frenado para una demanda de pedal entre 0 y 1. */
    public double calcularFuerzaFrenadoN(double demandaFreno) {
        return calcularRepartoFrenadoN(demandaFreno).fuerzaTotalN();
    }

    /**
     * Reparte la demanda de frenado entre los ejes.
     *
     * <p>La demanda se reparte en proporción a la carga dinámica de cada eje y se
     * recorta al agarre disponible. Como la transferencia de carga depende de la
     * deceleración y la deceleración depende de la fuerza total, el reparto se
     * resuelve por iteración de punto fijo.</p>
     */
    public RepartoFrenado calcularRepartoFrenadoN(double demandaFreno) {
        if (!Double.isFinite(demandaFreno)) {
            throw new IllegalArgumentException("La demanda de freno debe ser un valor finito.");
        }
        double demanda = Math.max(0, Math.min(1, demandaFreno));
        if (demanda == 0) {
            return new RepartoFrenado(0, 0);
        }
        double pesoN = masaKg * GRAVEDAD;
        // El pedal a fondo pide el agarre del eje con más adherencia; el reparto
        // y el recorte por eje deciden después cuánto llega a cada rueda.
        double fuerzaPedidaN = demanda * pesoN
                * Math.max(coeficienteFrenadoDelantero, coeficienteFrenadoTrasero);
        double desaceleracion = 0;
        for (int iteracion = 0; iteracion < ITERACIONES_PUNTO_FIJO; iteracion++) {
            double totalN = repartirEnEjes(desaceleracion, pesoN, fuerzaPedidaN).fuerzaTotalN();
            double siguienteMps2 = totalN / masaKg;
            boolean convergio = Math.abs(siguienteMps2 - desaceleracion) <= TOLERANCIA_DESACELERACION;
            desaceleracion = siguienteMps2;
            if (convergio) {
                break;
            }
        }
        // Las fuerzas se recalculan con la deceleración ya convergida para que
        // el reparto devuelto sea coherente con la carga dinámica que lo limita.
        return repartirEnEjes(desaceleracion, pesoN, fuerzaPedidaN);
    }

    private RepartoFrenado repartirEnEjes(double desaceleracion, double pesoN, double fuerzaPedidaN) {
        double transferenciaN = masaKg * desaceleracion * alturaCentroGravedadM / batallaM;
        double cargaDelanteraN = Math.max(0, pesoN * fraccionPesoDelantero + transferenciaN);
        double cargaTraseraN = Math.max(0, pesoN * (1.0 - fraccionPesoDelantero) - transferenciaN);
        double cargaTotalN = cargaDelanteraN + cargaTraseraN;
        return new RepartoFrenado(
                Math.min(fuerzaPedidaN * cargaDelanteraN / cargaTotalN,
                        coeficienteFrenadoDelantero * cargaDelanteraN),
                Math.min(fuerzaPedidaN * cargaTraseraN / cargaTotalN,
                        coeficienteFrenadoTrasero * cargaTraseraN));
    }
}
