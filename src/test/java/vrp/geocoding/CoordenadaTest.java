package vrp.geocoding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CoordenadaTest {

    @Test
    void exponeLatitudYLongitud() {
        Coordenada c = Coordenada.de(-34.6412, -58.5923);

        assertEquals(-34.6412, c.lat(), 1e-9);
        assertEquals(-58.5923, c.lon(), 1e-9);
    }

    @Test
    void aceptaLosLimitesDelRangoWgs84() {
        assertEquals(90.0, Coordenada.de(90.0, 180.0).lat());
        assertEquals(-90.0, Coordenada.de(-90.0, -180.0).lat());
    }

    @Test
    void rechazaLatitudFueraDeRango() {
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(90.0001, 0));
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(-91, 0));
    }

    @Test
    void rechazaLongitudFueraDeRango() {
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(0, 180.0001));
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(0, -181));
    }

    @Test
    void rechazaValoresNoFinitos() {
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(Double.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(Double.POSITIVE_INFINITY, 0));
        assertThrows(IllegalArgumentException.class, () -> Coordenada.de(0, Double.NEGATIVE_INFINITY));
    }

    @Test
    void detectaCoordenadasDentroDeArgentina() {
        assertTrue(Coordenada.de(-34.6037, -58.3816).enArgentina()); // CABA
        assertTrue(Coordenada.de(-24.7821, -65.4232).enArgentina()); // Salta
        assertTrue(Coordenada.de(-54.8019, -68.3030).enArgentina()); // Ushuaia
    }

    @Test
    void detectaCoordenadasFueraDeArgentina() {
        assertFalse(Coordenada.de(40.4168, -3.7038).enArgentina()); // Madrid
        assertFalse(Coordenada.de(4.7110, -74.0721).enArgentina()); // Bogotá
        assertFalse(Coordenada.de(0, 0).enArgentina());
        assertFalse(Coordenada.de(-34.6037, -50.0).enArgentina()); // océano al este del límite
    }

    @Test
    void toStringTieneFormatoLegible() {
        assertEquals("Coordenada[lat=-34.641200, lon=-58.592300]",
                Coordenada.de(-34.6412, -58.5923).toString());
    }
}
