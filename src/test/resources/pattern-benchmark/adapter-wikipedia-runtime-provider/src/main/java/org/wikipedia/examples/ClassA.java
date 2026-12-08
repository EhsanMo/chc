// Stub for https://en.wikipedia.org/w/index.php?title=Adapter_pattern&oldid=1340717395 (CC BY-SA 4.0)
package org.wikipedia.examples;

// Added: the page uses ClassA (the adaptee) and classA.getStringData() without declaring them.
public class ClassA {
    public String getStringData() {
        return toString();
    }
}
