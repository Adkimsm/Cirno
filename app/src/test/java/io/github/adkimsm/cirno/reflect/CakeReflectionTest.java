package io.github.adkimsm.cirno.reflect;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

public class CakeReflectionTest {
    private static class BaseSample {
        private int baseValue = 7;

        protected String baseTag() {
            return "base";
        }
    }

    private static class SubSample extends BaseSample {
        private String name = "cirno";

        private int zeroArg() {
            return 9;
        }
    }

    @Test
    public void findFieldCachesDeclaredInheritedAndMissingFields() {
        Field direct1 = CakeReflection.findField(SubSample.class, "name");
        Field direct2 = CakeReflection.findField(SubSample.class, "name");
        assertSame(direct1, direct2);

        Field inherited1 = CakeReflection.findField(SubSample.class, "baseValue");
        Field inherited2 = CakeReflection.findFieldIfExists(SubSample.class, "baseValue");
        assertSame(inherited1, inherited2);

        assertNull(CakeReflection.findFieldIfExists(SubSample.class, "nonExistent"));
        assertNull(CakeReflection.findFieldIfExists(SubSample.class, "nonExistent"));
        assertThrows(NoSuchFieldError.class, () -> CakeReflection.findField(SubSample.class, "nonExistent"));

        SubSample sample = new SubSample();
        assertEquals("cirno", CakeReflection.getObjectField(sample, "name"));
        assertEquals(7, CakeReflection.getIntField(sample, "baseValue"));
    }

    @Test
    public void zeroArgMethodCacheHandlesExactAndInheritedBestMatch() {
        Method m1 = CakeReflection.findMethodExact(SubSample.class, "zeroArg");
        Method m2 = CakeReflection.findMethodExact(SubSample.class, "zeroArg");
        assertSame(m1, m2);

        assertNull(CakeReflection.findMethodExactIfExists(SubSample.class, "missingZeroArg"));
        assertNull(CakeReflection.findMethodExactIfExists(SubSample.class, "missingZeroArg"));

        SubSample sample = new SubSample();
        assertEquals(9, CakeReflection.callMethod(sample, "zeroArg"));
        assertEquals("base", CakeReflection.callMethod(sample, "baseTag"));
        assertSame(CakeReflection.getParameterTypes(), CakeReflection.getParameterTypes());
    }
}
