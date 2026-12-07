package vrp.geocoding;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests de NominatimProvider contra un servidor HTTP embebido (sin red externa).
 */
class NominatimProviderTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger requests = new AtomicInteger();
    private final List<String> rawQueries = new CopyOnWriteArrayList<>();
    private final List<String> userAgents = new CopyOnWriteArrayList<>();
    private volatile Function<String, Respuesta> responder;

    record Respuesta(int status, String body) {
        static Respuesta json(String body) {
            return new Respuesta(200, body);
        }
    }

    @BeforeEach
    void iniciarServidor() throws IOException {
        responder = query -> Respuesta.json("[]");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            requests.incrementAndGet();
            rawQueries.add(exchange.getRequestURI().getRawQuery());
            userAgents.add(exchange.getRequestHeaders().getFirst("User-Agent"));

            Respuesta respuesta = responder.apply(exchange.getRequestURI().getRawQuery());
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
    void geocodificaConTextoLibreYArmaElRequestEsperado() {
        responder = query -> Respuesta.json("""
                [{"lat":"-34.6037","lon":"-58.3816","display_name":"Av. Rivadavia 17000, Haedo",
                  "address":{"house_number":"17000","road":"Avenida Rivadavia"}}]
                """);
        NominatimProvider provider = new NominatimProvider(baseUrl, 5, "dev@example.com", 0);
        Direccion direccion = new Direccion(
                "Av. Rivadavia 17000", "Haedo", "Buenos Aires", "1706", "Argentina");

        var resultados = provider.geocodificar(
                List.of(SolicitudGeocodificacion.de("A", direccion)));

        ResultadoGeocodificacion.Exitoso exitoso =
                assertInstanceOf(ResultadoGeocodificacion.Exitoso.class, resultados.get("A"));
        assertEquals(Coordenada.de(-34.6037, -58.3816), exitoso.coordenada());
        assertEquals("nominatim", exitoso.proveedor());
        assertEquals(0.9, exitoso.confianza(), 1e-9);

        String esperado = "q=" + URLEncoder.encode(direccion.textoCompleto(), UTF_8);
        assertTrue(rawQueries.get(0).contains(esperado), rawQueries.get(0));
        assertTrue(rawQueries.get(0).contains("format=json"));
        assertTrue(rawQueries.get(0).contains("limit=1"));
        assertTrue(rawQueries.get(0).contains("addressdetails=1"));
        assertTrue(userAgents.get(0).contains("dev@example.com"));
        assertFalse(provider.soportaLotes());
        assertFalse(provider.tieneCuota());
    }

    @Test
    void siNoEncuentraLaAlturaPedidaElResultadoEsAproximado() {
        // Sin numeracion, Nominatim devuelve el centro de la calle para cualquier altura.
        responder = query -> Respuesta.json("""
                [{"lat":"-34.6287","lon":"-58.7229","display_name":"Colectora Acceso Oeste Lado Sur",
                  "address":{"road":"Colectora Acceso Oeste Lado Sur"}}]
                """);
        NominatimProvider provider = new NominatimProvider(baseUrl, 5, "", 0);
        Direccion direccion = new Direccion("Colectora Sur Acceso Oeste 1300", "Ituzaingó",
                "Buenos Aires", "", "Argentina");

        ResultadoGeocodificacion.Exitoso exitoso = assertInstanceOf(
                ResultadoGeocodificacion.Exitoso.class,
                provider.geocodificar(List.of(SolicitudGeocodificacion.de("A", direccion))).get("A"));

        assertEquals(NominatimProvider.CONFIANZA_SIN_ALTURA, exitoso.confianza(), 1e-9);
        assertTrue(exitoso.confianza() < GeocodingChain.CONFIANZA_MINIMA_PRECISA);
    }

    @Test
    void aceptaCoordenadasFueraDeArgentinaConMenorConfianza() {
        responder = query -> Respuesta.json("""
                [{"lat":"40.4168","lon":"-3.7038","display_name":"Madrid","address":{"house_number":"1"}}]
                """);
        NominatimProvider provider = new NominatimProvider(baseUrl, 5, "", 0);

        ResultadoGeocodificacion.Exitoso exitoso = assertInstanceOf(
                ResultadoGeocodificacion.Exitoso.class,
                provider.geocodificar(List.of(solicitud())).get("A"));

        assertEquals(0.7, exitoso.confianza(), 1e-9);
    }

    @Test
    void devuelveNoEncontradaSiNoHayResultados() {
        NominatimProvider provider = new NominatimProvider(baseUrl, 5, "", 0);

        ResultadoGeocodificacion resultado = provider.geocodificar(List.of(solicitud())).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.NO_ENCONTRADA, resultado.motivoFallo());
    }

    @Test
    void devuelveProveedorNoDisponibleAnteErrorHttp() {
        responder = query -> new Respuesta(500, "{\"error\":\"boom\"}");
        NominatimProvider provider = new NominatimProvider(baseUrl, 5, "", 0);

        ResultadoGeocodificacion resultado = provider.geocodificar(List.of(solicitud())).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.PROVEEDOR_NO_DISPONIBLE, resultado.motivoFallo());
        assertTrue(resultado instanceof ResultadoGeocodificacion.Fallido fallido
                && fallido.detalle().contains("500"));
    }

    @Test
    void devuelveSinCoordenadasValidasParaCeroCero() {
        responder = query -> Respuesta.json("""
                [{"lat":"0","lon":"0","display_name":"Null Island"}]
                """);
        NominatimProvider provider = new NominatimProvider(baseUrl, 5, "", 0);

        ResultadoGeocodificacion resultado = provider.geocodificar(List.of(solicitud())).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.SIN_COORDENADAS_VALIDAS,
                resultado.motivoFallo());
    }

    @Test
    void devuelveErrorDeComunicacionSiElServidorNoResponde() {
        NominatimProvider provider = new NominatimProvider(baseUrl, 2, "", 0);
        detenerServidor();

        ResultadoGeocodificacion resultado = provider.geocodificar(List.of(solicitud())).get("A");

        assertEquals(ResultadoGeocodificacion.MotivoFallo.ERROR_COMUNICACION, resultado.motivoFallo());
    }

    @Test
    void respetaLaPausaEntreRequests() {
        responder = query -> Respuesta.json("""
                [{"lat":"-34.6037","lon":"-58.3816","display_name":"CABA"}]
                """);
        NominatimProvider provider = new NominatimProvider(baseUrl, 5, "", 150);

        long inicio = System.nanoTime();
        provider.geocodificar(List.of(solicitud()));
        provider.geocodificar(List.of(solicitud()));
        long transcurridoMs = (System.nanoTime() - inicio) / 1_000_000;

        assertEquals(2, requests.get());
        assertTrue(transcurridoMs >= 130,
                "Se esperaba al menos ~150 ms de pausa, transcurrió " + transcurridoMs + " ms");
    }

    private static SolicitudGeocodificacion solicitud() {
        return SolicitudGeocodificacion.de("A",
                Direccion.de("Av. Rivadavia 17000", "Haedo", "Buenos Aires"));
    }
}
