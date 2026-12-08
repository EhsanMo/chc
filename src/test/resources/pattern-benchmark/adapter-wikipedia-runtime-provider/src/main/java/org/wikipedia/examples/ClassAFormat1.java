// From https://en.wikipedia.org/w/index.php?title=Adapter_pattern&oldid=1340717395 (CC BY-SA 4.0)
package org.wikipedia.examples; // added: the page's snippet has no package

interface StringProvider {
    public String getStringData();
}

public class ClassAFormat1 implements StringProvider {
    private ClassA classA = null;

    public ClassAFormat1(final ClassA a) {
        classA = a;
    }

    public String getStringData() {
        return format(classA.getStringData());
    }

    private String format(final String sourceValue) {
        // Manipulate the source string into a format required 
        // by the object needing the source object's data
        return sourceValue.trim();
    }
}
