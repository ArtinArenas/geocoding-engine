package vrp.geocoding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DireccionTest {

    @Test
    void normalizaNulosYEspacios() {
        Direccion d = new Direccion(null, "  Haedo ", null, " 1706 ", "  ");

        assertEquals("", d.calle());
        assertEquals("Haedo", d.localidad());
        assertEquals("", d.provincia());
        assertEquals("1706", d.codigoPostal());
        assertEquals("Argentina", d.pais());
    }

    @Test
    void usaArgentinaComoPaisPorDefecto() {
        assertEquals("Argentina", new Direccion("Calle 1", "", "", "", null).pais());
        assertEquals("Argentina", new Direccion("Calle 1", "", "", "", "   ").pais());
        assertEquals("Uruguay", new Direccion("Calle 1", "", "", "", " Uruguay ").pais());
    }

    @Test
    void textoCompletoIncluyeTodosLosCamposNoVacios() {
        Direccion d = new Direccion("Av. Rivadavia 17000", "Haedo", "Buenos Aires", "1706", "Argentina");

        assertEquals("Av. Rivadavia 17000, Haedo, Buenos Aires, 1706, Argentina", d.textoCompleto());
    }

    @Test
    void textoCompletoOmiteCamposVacios() {
        Direccion d = new Direccion("Av. Cabildo 2200", "", "", "", "Argentina");

        assertEquals("Av. Cabildo 2200, Argentina", d.textoCompleto());
    }

    @Test
    void textoGeorefNoIncluyeCodigoPostalNiPais() {
        Direccion d = new Direccion("Av. Rivadavia 17000", "Haedo", "Buenos Aires", "1706", "Argentina");

        assertEquals("Av. Rivadavia 17000, Haedo, Buenos Aires", d.textoGeoref());
    }

    @Test
    void validaParaGeorefExigeCalleYProvincia() {
        assertTrue(Direccion.de("Calle 50 800", "La Plata", "Buenos Aires").validaParaGeoref());
        assertFalse(Direccion.de("Calle 50 800", "La Plata", "").validaParaGeoref());
        assertFalse(Direccion.de("", "La Plata", "Buenos Aires").validaParaGeoref());
        assertFalse(Direccion.deTextoLibre("  ").validaParaGeoref());
    }

    @Test
    void tieneDatosConCualquierCampoUtil() {
        assertTrue(Direccion.deTextoLibre("Av. Rivadavia 17000").tieneDatos());
        assertTrue(new Direccion("", "Haedo", "", "", null).tieneDatos());
        assertTrue(new Direccion("", "", "Buenos Aires", "", null).tieneDatos());
        assertFalse(new Direccion("", " ", "", "", null).tieneDatos());
    }

    @Test
    void factoriesArmanDireccionesEsperadas() {
        Direccion estructurada = Direccion.de("Calle 50 800", "La Plata", "Buenos Aires");
        assertEquals("Calle 50 800", estructurada.calle());
        assertEquals("Argentina", estructurada.pais());

        Direccion libre = Direccion.deTextoLibre("Av. Rivadavia 17000, Haedo, Buenos Aires");
        assertEquals("Av. Rivadavia 17000, Haedo, Buenos Aires", libre.calle());
        assertTrue(libre.tieneDatos());
        assertFalse(libre.validaParaGeoref());
    }
}
