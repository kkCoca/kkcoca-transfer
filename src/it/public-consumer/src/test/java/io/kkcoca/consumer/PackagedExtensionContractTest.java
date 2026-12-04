package io.kkcoca.consumer;

import org.junit.Assert;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/** 验证自动配置扩展契约随发布 JAR 交付。 */
public class PackagedExtensionContractTest {

    @Test
    public void shouldExposeExtensionContractFromPackagedJar() throws Exception {
        InputStream input = getClass().getClassLoader().getResourceAsStream(
                "META-INF/kkcoca-transfer-extension-contract.txt");
        Assert.assertNotNull("Packaged JAR should contain the extension contract", input);

        Set<String> keys = new LinkedHashSet<String>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String value = line.trim();
                if (value.isEmpty() || value.startsWith("#")) {
                    continue;
                }
                String[] columns = value.split("\\|", -1);
                Assert.assertEquals("Invalid extension contract line: " + value,
                        4, columns.length);
                Assert.assertTrue("Duplicate extension contract entry: " + value,
                        keys.add(columns[0] + "|" + columns[1]));
            }
        }

        Assert.assertTrue(keys.contains("aggregate|io.kkcoca.transfer.TransferInstance"));
        Assert.assertTrue(keys.contains("replace|io.kkcoca.transfer.TransferEngine"));
        Assert.assertTrue(keys.stream().anyMatch(key -> key.startsWith("replace-whole|")));
        Assert.assertTrue(keys.stream().anyMatch(key -> key.startsWith("internal|")));
        Assert.assertFalse(keys.stream().anyMatch(key -> key.startsWith("decorate|")));
    }
}
