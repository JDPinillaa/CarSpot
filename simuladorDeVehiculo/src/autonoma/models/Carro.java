package autonoma.models;

import autonoma.models.fisica.ModeloAdherenciaLongitudinal;
import autonoma.models.fisica.ResistenciaCarretera;
import autonoma.models.motores.Motor;
import autonoma.models.transmisiones.CajaCambios;

/** Base abstracta con el estado y la dinámica longitudinal SI de un vehículo. */
public abstract class Carro {
    private static final double RETARDO_CAMBIO_S = 0.16; // estimación de retardo en cambio
    private static final double FRACCION_PAR_DURANTE_CAMBIO = 0.75; // transferencia de par estimada
    // Retención del motor encendido y fricción/bombeo con el motor apagado.
    private static final double FRACCION_PAR_FRENO_MOTOR = 0.12;
    private static final double FRACCION_PAR_FRICCION_MOTOR_APAGADO = 0.18;
    // Por debajo de este umbral el planeo se detiene en lugar de arrastrarse.
    private static final double VELOCIDAD_PARADO_MPS = 0.25;

    private final String nombre;
    private final Motor motor;
    private final CajaCambios cajaCambios;
    private final double masaKg;
    private final ResistenciaCarretera resistenciaCarretera;
    private final ModeloAdherenciaLongitudinal modeloAdherencia;
    private final double radioRuedaM;
    private boolean encendido;
    private double velocidadMps;
    private double acelerador;
    private double freno;
    private double revoluciones;
    private double tiempoCambioRestante;
    private boolean puntoMuerto;

    protected Carro(String nombre, Motor motor, CajaCambios cajaCambios, double masaKg,
            double radioRuedaM, ResistenciaCarretera resistenciaCarretera,
            ModeloAdherenciaLongitudinal modeloAdherencia) {
        if (nombre == null || nombre.isBlank()) {
            throw new IllegalArgumentException("El nombre del vehículo es obligatorio.");
        }
        if (motor == null || cajaCambios == null
                || resistenciaCarretera == null || modeloAdherencia == null) {
            throw new IllegalArgumentException("El tren motriz y los modelos físicos son obligatorios.");
        }
        if (!Double.isFinite(masaKg) || masaKg <= 0 || !Double.isFinite(radioRuedaM) || radioRuedaM <= 0) {
            throw new IllegalArgumentException("La masa y el radio de rueda deben ser positivos y finitos.");
        }
        this.nombre = nombre;
        this.motor = motor;
        this.cajaCambios = cajaCambios;
        this.masaKg = masaKg;
        this.resistenciaCarretera = resistenciaCarretera;
        this.modeloAdherencia = modeloAdherencia;
        this.radioRuedaM = radioRuedaM;
        revoluciones = motor.getRevolucionesMinimas();
    }

    public void encender() {
        if (encendido) return;
        encendido = true;
        revoluciones = Math.max(revoluciones, motor.getRevolucionesMinimas());
    }

    public void apagar() {
        if (!encendido) return;
        encendido = false;
        acelerador = 0;
        revoluciones = 0;
    }

    public void setAcelerador(double valor) {
        acelerador = encendido ? limitarEntrada(valor) : 0;
    }

    public void setFreno(double valor) {
        freno = limitarEntrada(valor);
        if (freno > 0.05) acelerador = 0;
    }

    /** Desembraga (true) o vuelve a embragar (false): punto muerto o embrague pisado. */
    public void setPuntoMuerto(boolean valor) {
        puntoMuerto = valor;
    }

    /** Avanza el modelo por un paso en segundos; dt se limita para evitar saltos al pausar la UI. */
    public void actualizar(double dt) {
        if (!Double.isFinite(dt) || dt <= 0) return;
        double paso = Math.min(dt, 0.05);
        // En punto muerto o con el embrague pisado la caja no arrastra al motor.
        boolean transmite = !puntoMuerto;
        int marchaAntes = cajaCambios.getMarchaActual();
        boolean permitirCambio = tiempoCambioRestante <= 0;
        if (encendido && transmite) {
            cajaCambios.actualizar(velocidadMps, motor, acelerador, radioRuedaM, permitirCambio);
            if (cajaCambios.getMarchaActual() != marchaAntes) {
                int saltos = Math.abs(cajaCambios.getMarchaActual() - marchaAntes);
                tiempoCambioRestante = RETARDO_CAMBIO_S * saltos;
            }
        }
        int rpmCalculadas = !encendido ? 0
                : !transmite ? motor.getRevolucionesMinimas()
                : cajaCambios.getRevoluciones();
        if (encendido && velocidadMps < 0.5) rpmCalculadas = motor.getRevolucionesMinimas();
        revoluciones = rpmCalculadas;

        double rpmMecanicas = velocidadMps * cajaCambios.getRelacionActual()
                * cajaCambios.getRelacionFinal() * 60.0 / (2.0 * Math.PI * radioRuedaM);
        boolean enCorteInyeccion = rpmMecanicas >= motor.getRevolucionesMaximas();
        double fuerzaMotorEnRuedas = enCorteInyeccion ? 0 : motor.getParNm(revoluciones)
                * cajaCambios.getRelacionActual() * cajaCambios.getRelacionFinal()
                * cajaCambios.getEficiencia() / radioRuedaM;
        double fuerzaTraccion = transmite ? acelerador * fuerzaMotorEnRuedas : 0;
        fuerzaTraccion = modeloAdherencia.limitarFuerzaTraccionN(fuerzaTraccion);

        double fuerzaResistencia = resistenciaCarretera.calcularFuerzaN(velocidadMps);
        double fuerzaFrenado = modeloAdherencia.calcularFuerzaFrenadoN(freno);
        double fuerzaMotor;
        if (!transmite) {
            // Desembragado: sin tracción y sin arrastre del motor.
            fuerzaMotor = 0;
        } else if (!encendido) {
            // Sin combustión el motor sigue frenando mientras la marcha esté
            // engranada: fricción interna, bombeo y accesorios.
            fuerzaMotor = -calcularFrenoMotor(rpmMecanicas, FRACCION_PAR_FRICCION_MOTOR_APAGADO);
        } else if (acelerador > 0) {
            fuerzaMotor = fuerzaTraccion;
        } else {
            fuerzaMotor = -calcularFrenoMotor(revoluciones, FRACCION_PAR_FRENO_MOTOR);
        }

        if (tiempoCambioRestante > 0) {
            fuerzaMotor *= FRACCION_PAR_DURANTE_CAMBIO;
            tiempoCambioRestante = Math.max(0, tiempoCambioRestante - paso);
        }
        double aceleracion = (fuerzaMotor - fuerzaFrenado - fuerzaResistencia) / masaKg;
        velocidadMps = Math.max(0, velocidadMps + aceleracion * paso);
        if (acelerador == 0 && velocidadMps < VELOCIDAD_PARADO_MPS) {
            velocidadMps = 0;
        }
        double velocidadMaxima = motor.getVelocidadMaxima() / 3.6;
        if (velocidadMps >= velocidadMaxima) {
            velocidadMps = velocidadMaxima;
            if (acelerador > 0) revoluciones = Math.min(revoluciones, motor.getRevolucionesMaximas());
        }
    }

    private double calcularFrenoMotor(double rpm, double fraccionPar) {
        if (velocidadMps < 0.5) return 0;
        double rpmEfectivas = Math.min(rpm, motor.getRevolucionesMaximas() - 1);
        return motor.getParNm(rpmEfectivas) * fraccionPar * cajaCambios.getRelacionActual()
                * cajaCambios.getRelacionFinal() / radioRuedaM;
    }

    private static double limitarEntrada(double valor) {
        if (!Double.isFinite(valor)) throw new IllegalArgumentException("El pedal debe ser un valor finito.");
        return Math.max(0, Math.min(1, valor));
    }

    public void cambiarMarcha(int direccion) {
        if (!cajaCambios.esManual() || direccion == 0) return;
        int marchaAntes = cajaCambios.getMarchaActual();
        cajaCambios.cambiarMarcha(direccion);
        if (cajaCambios.getMarchaActual() != marchaAntes) {
            double rpmDestino = velocidadMps * cajaCambios.getRelacionActual()
                    * cajaCambios.getRelacionFinal() * 60.0 / (2.0 * Math.PI * radioRuedaM);
            if (direccion < 0 && rpmDestino > motor.getRevolucionesMaximas()) {
                cajaCambios.cambiarMarcha(1);
                return;
            }
            tiempoCambioRestante = RETARDO_CAMBIO_S
                    * Math.abs(cajaCambios.getMarchaActual() - marchaAntes);
        }
    }

    public String getNombre() { return nombre; }
    public int getVelocidadActual() { return (int) Math.round(velocidadMps * 3.6); }
    public double getVelocidadMps() { return velocidadMps; }
    public int getRevoluciones() { return encendido ? (int) Math.round(revoluciones) : 0; }
    public int getRevolucionesMaximas() { return motor.getRevolucionesMaximas(); }
    public int getMarchaActual() { return cajaCambios.getMarchaActual(); }
    public int getNumeroMarchas() { return cajaCambios.getNumeroMarchas(); }
    public String getTipoTransmision() { return cajaCambios.getTipo(); }
    public boolean isManual() { return cajaCambios.esManual(); }
    public boolean isEncendido() { return encendido; }
    public boolean isPuntoMuerto() { return puntoMuerto; }
    public Motor getMotor() { return motor; }
    public CajaCambios getCajaCambios() { return cajaCambios; }
    public double getMasaKg() { return masaKg; }

    @Override
    public String toString() { return nombre; }
}
