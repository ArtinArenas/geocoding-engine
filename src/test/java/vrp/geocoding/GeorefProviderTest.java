package vrp.geocoding;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests de GeorefProvider contra un servidor HTTP embebido (sin red externa).
 */
class GeorefProviderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Coordenada CABA = Coordenada.de(-34.6037, -58.3816);
    private static final Coordenada CORDOBA = Coordenada.de(-31.4201, -64.1888);

    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger requests = new AtomicInteger();
    private final List<String> cuerpos = new CopyOnWriteArrayList<>();
    private final List<String> rutas = new CopyOnWriteArrayList<>();
    private volatile Function<String, Respuesta> responder;

    record Respuesta(int status, String body) {
        static Respuesta json(String body) {
            return new Respuesta(200, body);
        }
    }

    @BeforeEach
    void iniciarServidor() throws IOException {
        responder = cuerpo -> Respuesta.json(respuestaEco(cuerpo));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/direcciones", exchange -> {
            requests.incrementAndGet();
            rutas.add(exchange.getRequestURI().getPath());
            String cuerpo = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            cuerpos.add(cuerpo);

            Respuesta respuesta = responder.apply(cuerpo);
            byte[] salida = respuesta.body().getBytes(UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(respuesta.status(), salida.length);
            try (var out = exchange.getResponseBody()) {
                out.write(salida);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void detenerServidor() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void geocodificaUnLoteYArmaElRequestEsperado() {
        responder = cuerpo -> Respuesta.json(respuestaGeoref(List.of(CABA, CORDOBA)));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        var resultados = provider.geocodificar(List.of(
                solicitud("A", "Av. Rivadavia 17000", "Haedo", "Buenos Aires"),
                solicitud("B", "Av. Colón 500", "Córdoba", "Córdoba")));

        assertEquals(2, resultados.size());

        ResultadoGeocodificacion.Exitoso a =
                assertInstanceOf(ResultadoGeocodificacion.Exitoso.class, resultados.get("A"));
        assertEquals(CABA, a.coordenada());
        assertEquals("georef", a.proveedor());
        assertEquals(0.95, a.confianza(), 1e-9);
        assertEquals(CORDOBA, resultados.get("B").coordenada());

        assertEquals(List.of("/direcciones"), rutas);
        assertEquals(1, requests.get());

        JsonNode body = leer(cuerpos.get(0));
        assertEquals(2, body.path("direcciones").size());
        assertEquals("Av. Rivadavia 17000", body.at("/direcciones/0/direccion").asText());
        assertEquals("Haedo", body.at("/direcciones/0/localidad").asText());
        assertEquals("Buenos Aires", body.at("/direcciones/0/provincia").asText());
        assertFalse(body.at("/direcciones/0").has("codigoPostal"));
    }

    @Test
    void aceptaElCampoCoordenadasComoRespaldo() {
        responder = cuerpo -> Respuesta.json("""
                {"resultados":[{"cantidad":1,"direcciones":[{
                  "coordenadas":{"lat":-34.6037,"lon":-58.3816}
                }]}]}
                """);
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        ResultadoGeocodificacion resultado =
                provider.geocodificar(List.of(solicitud("A", "Calle 1", "", "Buenos Aires"))).get("A");

        assertEquals(CABA, resultado.coordenada());
    }

    @Test
    void devuelveNoEncontradaCuandoNoHayCantidad() {
        responder = cuerpo -> Respuesta.json(respuestaGeoref(java.util.Collections.singletonList(null)));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        ResultadoGeocodificacion resultado =
                provider.geocodificar(List.of(solicitud("A", "Calle Falsa 123", "", "Buenos Aires"))).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA, resultado.motivoFallo());
    }

    @Test
    void devuelveNoEncontradaCuandoLasCoordenadasSonCero() {
        responder = cuerpo -> Respuesta.json(respuestaGeoref(List.of(Coordenada.de(0, 0))));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        ResultadoGeocodificacion resultado =
                provider.geocodificar(List.of(solicitud("A", "Calle 1", "", "Buenos Aires"))).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA, resultado.motivoFallo());
    }

    @Test
    void devuelveFueraDeAreaSiGeorefRespondeFueraDeArgentina() {
        responder = cuerpo -> Respuesta.json(respuestaGeoref(List.of(Coordenada.de(40.4168, -3.7038))));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        ResultadoGeocodificacion resultado =
                provider.geocodificar(List.of(solicitud("A", "Calle 1", "", "Buenos Aires"))).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.FUERA_DE_AREA, resultado.motivoFallo());
    }

    @Test
    void devuelveProveedorNoDisponibleAnteErrorHttp() {
        responder = cuerpo -> new Respuesta(503, "{\"error\":\"sin servicio\"}");
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        ResultadoGeocodificacion resultado =
                provider.geocodificar(List.of(solicitud("A", "Calle 1", "", "Buenos Aires"))).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.PROVEEDOR_NO_DISPONIBLE, resultado.motivoFallo());
        assertTrue(resultado instanceof ResultadoGeocodificacion.Fallido fallido
                && fallido.detalle().contains("503"));
    }

    @Test
    void devuelveErrorInternoSiLaRespuestaNoCoincideConElLote() {
        responder = cuerpo -> Respuesta.json(respuestaGeoref(List.of(CABA)));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        var resultados = provider.geocodificar(List.of(
                solicitud("A", "Calle 1", "", "Buenos Aires"),
                solicitud("B", "Calle 2", "", "Buenos Aires")));

        assertEquals(ResultadoGeocodificacion.MotivoFallo.ERROR_INTERNO, resultados.get("A").motivoFallo());
        assertEquals(ResultadoGeocodificacion.MotivoFallo.ERROR_INTERNO, resultados.get("B").motivoFallo());
    }

    @Test
    void noConsultaSiLaDireccionNoTieneCalleOProvincia() {
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);
        Direccion soloLocalidad = new Direccion("", "Haedo", "", "", null);

        var resultados = provider.geocodificar(
                List.of(SolicitudGeocodificacion.de("A", soloLocalidad)));

        assertEquals(ResultadoGeocodificacion.MotivoFallo.DIRECCION_INVALIDA,
                resultados.get("A").motivoFallo());
        assertEquals(0, requests.get());
        assertFalse(provider.acepta(soloLocalidad));
        assertTrue(provider.acepta(Direccion.de("Calle 1", "", "Buenos Aires")));
    }

    @Test
    void divideEnLotesDeCien() {
        responder = cuerpo -> Respuesta.json(respuestaEco(cuerpo));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        var solicitudes = new ArrayList<SolicitudGeocodificacion>();
        for (int i = 0; i < 150; i++) {
            solicitudes.add(solicitud("S" + i, "Calle " + i, "Haedo", "Buenos Aires"));
        }

        var resultados = provider.geocodificar(solicitudes);

        assertEquals(2, requests.get());
        assertEquals(150, resultados.size());
        assertTrue(resultados.values().stream().allMatch(ResultadoGeocodificacion::esExitoso));
        assertEquals(100, leer(cuerpos.get(0)).path("direcciones").size());
        assertEquals(50, leer(cuerpos.get(1)).path("direcciones").size());
    }

    @Test
    void respetaLaCuotaDiariaDeMilConsultas() {
        responder = cuerpo -> Respuesta.json(respuestaEco(cuerpo));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        var solicitudes = new ArrayList<SolicitudGeocodificacion>();
        for (int i = 0; i < 1001; i++) {
            solicitudes.add(solicitud("S" + i, "Calle " + i, "Haedo", "Buenos Aires"));
        }

        var resultados = provider.geocodificar(solicitudes);

        assertEquals(10, requests.get());
        assertEquals(1001, resultados.size());
        assertEquals(1000, resultados.values().stream().filter(ResultadoGeocodificacion::esExitoso).count());
        assertEquals(ResultadoGeocodificacion.MotivoFallo.CUOTA_EXCEDIDA,
                resultados.get("S1000").motivoFallo());
        assertEquals(0, provider.cuotaDisponible());
    }

    @Test
    void descuentaLaCuotaSoloDeLasConsultasExitosas() {
        responder = cuerpo -> Respuesta.json(respuestaGeoref(List.of(CABA, CORDOBA)));
        GeorefProvider provider = new GeorefProvider(baseUrl, 5);

        assertEquals(1000, provider.cuotaDisponible());
        provider.geocodificar(List.of(
                solicitud("A", "Calle 1", "", "Buenos Aires"),
                solicitud("B", "Calle 2", "", "Buenos Aires")));

        assertEquals(998, provider.cuotaDisponible());
    }

    private static String respuestaGeoref(List<Coordenada> coordenadas) {
        ArrayNode resultados = MAPPER.createArrayNode();
        for (Coordenada coordenada : coordenadas) {
            ObjectNode resultado = resultados.addObject();
            if (coordenada == null) {
                resultado.put("cantidad", 0);
                continue;
            }
            resultado.put("cantidad", 1);
            ObjectNode direccion = resultado.putArray("direcciones").addObject();
            direccion.putObject("ubicacion")
                    .put("lat", coordenada.lat())
                    .put("lon", coordenada.lon());
        }
        ObjectNode raiz = MAPPER.createObjectNode();
        raiz.set("resultados", resultados);
        return escribir(raiz);
    }

    /** Responde un resultado exitoso (CABA) por cada dirección recibida. */
    private static String respuestaEco(String cuerpoJson) {
        JsonNode direcciones = leer(cuerpoJson).path("direcciones");
        List<Coordenada> coordenadas = new ArrayList<>();
        for (int i = 0; i < direcciones.size(); i++) {
            coordenadas.add(CABA);
        }
        return respuestaGeoref(coordenadas);
    }

    private static SolicitudGeocodificacion solicitud(String id, String calle, String localidad, String provincia) {
        return SolicitudGeocodificacion.de(id, new Direccion(calle, localidad, provincia, "", null));
    }

    private static JsonNode leer(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String escribir(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
