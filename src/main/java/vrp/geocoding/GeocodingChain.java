package vrp.geocoding;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cadena de proveedores de geocodificación con fallback inteligente y manejo de cuotas.
 * <p>
 * Funcionamiento:
 * <ol>
 *   <li>Intenta el primer proveedor (principal) con todas las solicitudes</li>
 *   <li>Las que fallen (no encontradas, error, fuera de área, cuota excedida) pasan al siguiente proveedor</li>
 *   <li>Si un proveedor tiene cuota y se excede, las excedentes pasan al siguiente directamente</li>
 *   <li>Los proveedores sin cuota (como Nominatim) reciben solo lo que los anteriores no resolvieron</li>
 *   <li>El último proveedor es el fallback final</li>
 * </ol>
 * <p>
 * Optimizaciones:
 * <ul>
 *   <li>Evita peticiones innecesarias: no reintenta direcciones ya resueltas</li>
 *   <li>Respeta cuotas: solo envía hasta el límite disponible</li>
 *   <li>Batching inteligente: agrupa en lotes según capacidad del proveedor</li>
 *   <li>Orden configurable: el orden de la lista define la prioridad</li>
 * </ul>
 */
public final class GeocodingChain {

    private static final Logger LOG = LoggerFactory.getLogger(GeocodingChain.class);

    /**
     * Por debajo de esta confianza un resultado se considera aproximado (por ejemplo, el centro
     * de la calle cuando no se encontro la altura): se guarda como reserva y se prueba el
     * siguiente proveedor. Solo se usa si ninguno devuelve algo mas preciso.
     */
    static final double CONFIANZA_MINIMA_PRECISA = 0.6;

    private final List<GeocodingProvider> proveedores;

    public GeocodingChain(List<GeocodingProvider> proveedores) {
        this.proveedores = List.copyOf(Objects.requireNonNull(proveedores, "Lista de proveedores no puede ser null"));
        if (proveedores.isEmpty()) {
            throw new IllegalArgumentException("Debe haber al menos un proveedor");
        }
        // Log de configuración
        for (int i = 0; i < proveedores.size(); i++) {
            GeocodingProvider p = proveedores.get(i);
            LOG.info("GeocodingChain: proveedor {} = {} (cuota={}, lotes={}, maxLote={})",
                    i, p.nombre(), p.tieneCuota(), p.soportaLotes(), p.tamanoMaximoLote());
        }
    }

    /**
     * Resuelve las direcciones probando los proveedores en orden de preferencia.
     *
     * @param solicitudes Lista de direcciones a geocodificar (cada una con su ID)
     * @return Mapa id -> ResultadoGeocodificacion con el mejor resultado obtenido
     */
    public Map<String, ResultadoGeocodificacion> resolver(List<SolicitudGeocodificacion> solicitudes) {
        Objects.requireNonNull(solicitudes, "Lista de solicitudes no puede ser null");

        if (solicitudes.isEmpty()) {
            return Map.of();
        }

        LOG.info("GeocodingChain: iniciando geocodificación de {} direcciones", solicitudes.size());

        Map<String, ResultadoGeocodificacion> resultadosFinales = new LinkedHashMap<>();
        Map<String, List<ResultadoGeocodificacion>> historialFallos = new LinkedHashMap<>();
        Map<String, ResultadoGeocodificacion.Exitoso> aproximados = new LinkedHashMap<>();

        // Solicitudes pendientes de resolver
        List<SolicitudGeocodificacion> pendientes = new ArrayList<>(solicitudes);

        // Probar cada proveedor en orden
        for (int i = 0; i < proveedores.size(); i++) {
            GeocodingProvider proveedor = proveedores.get(i);

            if (pendientes.isEmpty()) {
                LOG.debug("GeocodingChain: todas resueltas, saltando proveedor {}", proveedor.nombre());
                break;
            }

            LOG.debug("GeocodingChain: proveedor {} ({}) procesando {} solicitudes pendientes",
                    i, proveedor.nombre(), pendientes.size());

            // Las direcciones que este proveedor no acepta quedan pendientes para el siguiente
            Map<String, SolicitudGeocodificacion> siguientesPendientes = new LinkedHashMap<>();
            for (SolicitudGeocodificacion s : pendientes) {
                if (!proveedor.acepta(s.direccion())) {
                    siguientesPendientes.putIfAbsent(s.id(), s);
                }
            }

            // Determinar cuáles enviar a este proveedor
            List<SolicitudGeocodificacion> paraEsteProveedor = determinarSolicitudesParaProveedor(
                    pendientes, proveedor);

            if (paraEsteProveedor.isEmpty()) {
                LOG.debug("GeocodingChain: proveedor {} no tiene solicitudes para procesar", proveedor.nombre());
                pendientes = new ArrayList<>(siguientesPendientes.values());
                continue;
            }

            // Geocodificar con este proveedor
            Map<String, ResultadoGeocodificacion> resultados;
            try {
                resultados = proveedor.geocodificar(paraEsteProveedor);
            } catch (RuntimeException e) {
                LOG.error("GeocodingChain: proveedor {} lanzó excepción", proveedor.nombre(), e);
                resultados = Map.of();
            }

            // Clasificar resultados
            for (SolicitudGeocodificacion s : paraEsteProveedor) {
                ResultadoGeocodificacion r = resultados.get(s.id());

                // Éxito: coordenada válida en Argentina
                if (r instanceof ResultadoGeocodificacion.Exitoso exitoso
                        && r.coordenada() != null && r.coordenada().enArgentina()) {
                    if (exitoso.confianza() >= CONFIANZA_MINIMA_PRECISA) {
                        resultadosFinales.put(s.id(), r);
                        aproximados.remove(s.id());
                        LOG.trace("GeocodingChain: {} resuelto por {}", s.id(), proveedor.nombre());
                    } else {
                        // Aproximado: se guarda el mejor y se sigue buscando uno preciso.
                        aproximados.merge(s.id(), exitoso,
                                (previo, nuevo) -> nuevo.confianza() > previo.confianza() ? nuevo : previo);
                        siguientesPendientes.putIfAbsent(s.id(), s);
                        LOG.debug("GeocodingChain: {} aproximado por {} (confianza {}), se prueba el siguiente",
                                s.id(), proveedor.nombre(), exitoso.confianza());
                    }
                    continue;
                }

                // Fallo: registrar para siguiente proveedor
                ResultadoGeocodificacion fallo;
                if (r == null) {
                    fallo = ResultadoGeocodificacion.Fallido.de(
                            ResultadoGeocodificacion.MotivoFallo.PROVEEDOR_NO_DISPONIBLE,
                            "sin respuesta",
                            proveedor.nombre());
                } else if (r.esExitoso()) {
                    // Éxito pero fuera de Argentina
                    fallo = ResultadoGeocodificacion.Fallido.de(
                            ResultadoGeocodificacion.MotivoFallo.FUERA_DE_AREA,
                            "coordenadas fuera de Argentina: " + r.coordenada(),
                            proveedor.nombre());
                } else {
                    fallo = r;
                }

                historialFallos.computeIfAbsent(s.id(), k -> new ArrayList<>()).add(fallo);
                siguientesPendientes.putIfAbsent(s.id(), s);
            }

            // Si el proveedor tiene cuota, las que exceden el límite pasan directo al siguiente.
            // Se calcula sobre las solicitudes aceptadas y se usa el id como clave para no
            // reenviar direcciones ya resueltas ni duplicar las que el proveedor marcó por cuota.
            if (proveedor.tieneCuota()) {
                int cuota = proveedor.cuotaDisponible();
                if (cuota >= 0 && paraEsteProveedor.size() > cuota) {
                    List<SolicitudGeocodificacion> excedenCuota =
                            paraEsteProveedor.subList(cuota, paraEsteProveedor.size());
                    LOG.debug("GeocodingChain: {} solicitudes exceden cuota de {}, pasan al siguiente proveedor",
                            excedenCuota.size(), proveedor.nombre());
                    excedenCuota.stream()
                            .filter(s -> !resultadosFinales.containsKey(s.id()))
                            .forEach(s -> siguientesPendientes.putIfAbsent(s.id(), s));
                }
            }

            pendientes = new ArrayList<>(siguientesPendientes.values());
        }

        // Lo que ningún proveedor resolvió: determinar mejor error
        for (SolicitudGeocodificacion s : pendientes) {
            ResultadoGeocodificacion.Exitoso aproximado = aproximados.get(s.id());
            if (aproximado != null) {
                resultadosFinales.put(s.id(), aproximado);
                continue;
            }
            List<ResultadoGeocodificacion> fallos = historialFallos.getOrDefault(s.id(), List.of());
            ResultadoGeocodificacion mejorError = seleccionarMejorError(fallos);
            resultadosFinales.put(s.id(), mejorError);
        }

        long exitosos = resultadosFinales.values().stream().filter(ResultadoGeocodificacion::esExitoso).count();
        LOG.info("GeocodingChain: completado - {} exitosas, {} fallidas de {} total",
                exitosos, resultadosFinales.size() - exitosos, solicitudes.size());

        return resultadosFinales;
    }

    /**
     * Determina qué solicitudes enviar a un proveedor específico.
     * Tanto el principal como los fallbacks reciben solo las direcciones que el proveedor
     * puede intentar con los datos disponibles.
     */
    private List<SolicitudGeocodificacion> determinarSolicitudesParaProveedor(
            List<SolicitudGeocodificacion> pendientes,
            GeocodingProvider proveedor) {

        return pendientes.stream()
                .filter(s -> proveedor.acepta(s.direccion()))
                .toList();
    }

    /**
     * Selecciona el error más informativo de la lista de fallos.
     * Prioridad: NO_ENCONTRADA > FUERA_DE_AREA > CUOTA_EXCEDIDA > PROVEEDOR_NO_DISPONIBLE > ERROR_COMUNICACION > DIRECCION_INVALIDA > ERROR_INTERNO > SIN_COORDENADAS_VALIDAS
     * Si ningún proveedor intentó la dirección (ninguno la aceptó), devuelve DIRECCION_INVALIDA.
     */
    private ResultadoGeocodificacion seleccionarMejorError(List<ResultadoGeocodificacion> fallos) {

        if (fallos.isEmpty()) {
            return ResultadoGeocodificacion.Fallido.de(
                    ResultadoGeocodificacion.MotivoFallo.DIRECCION_INVALIDA,
                    "ningún proveedor aceptó la dirección (faltan datos mínimos)",
                    "none");
        }

        // Ordenar por prioridad del motivo (el más específico primero)
        ResultadoGeocodificacion.MotivoFallo[] prioridad = {
                ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA,
                ResultadoGeocodificacion.MotivoFallo.FUERA_DE_AREA,
                ResultadoGeocodificacion.MotivoFallo.CUOTA_EXCEDIDA,
                ResultadoGeocodificacion.MotivoFallo.PROVEEDOR_NO_DISPONIBLE,
                ResultadoGeocodificacion.MotivoFallo.ERROR_COMUNICACION,
                ResultadoGeocodificacion.MotivoFallo.DIRECCION_INVALIDA,
                ResultadoGeocodificacion.MotivoFallo.ERROR_INTERNO,
                ResultadoGeocodificacion.MotivoFallo.SIN_COORDENADAS_VALIDAS
        };

        for (ResultadoGeocodificacion.MotivoFallo m : prioridad) {
            for (ResultadoGeocodificacion f : fallos) {
                if (f instanceof ResultadoGeocodificacion.Fallido fallido && fallido.motivo() == m) {
                    return f;
                }
            }
        }

        // Fallback: el primero
        return fallos.get(0);
    }

    /**
     * Obtiene la lista de proveedores configurados (para inspección).
     */
    public List<GeocodingProvider> getProveedores() {
        return proveedores;
    }
}