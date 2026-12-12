package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.TreeMap;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.money.CurrencyUnit;

/**
 * Taxonomies survive saving in every file format and converting between them.
 */
@RunWith(Parameterized.class)
@SuppressWarnings("nls")
public class TaxonomyPersistenceMatrixTest
{
    private static final char[] PASSWORD = "secret".toCharArray();
    private static final int[] WEIGHTS = { 0, 1, 2, 99, 3333, 6667, 9999, 10000 };

    /** exactly the formats the application offers */
    @Parameters(name = "{0}")
    public static ClientFileType[] formats()
    {
        return ClientFileType.values();
    }

    @Parameter
    public ClientFileType format;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void testThatSavingAndLoadingKeepsTaxonomies() throws IOException
    {
        var client = richClient();
        var expected = describe(client);

        var first = saveAndLoad(client, format);
        assertThat(describe(first), is(expected));

        var second = saveAndLoad(first, format);
        assertThat(describe(second), is(expected));
    }

    @Test
    public void testThatConversionToEveryOtherFormatKeepsTaxonomies() throws IOException
    {
        var client = saveAndLoad(richClient(), format);
        var expected = describe(client);

        for (var other : ClientFileType.values())
            assertThat(other.toString(), describe(saveAndLoad(client, other)), is(expected));
    }

    @Test
    public void testThatRemovedVehiclesDoNotReappear() throws IOException
    {
        var client = richClient();
        client.removeSecurity(client.getSecurities().get(0));
        client.removeAccount(client.getAccounts().get(0));

        var loaded = saveAndLoad(client, format);

        assertThat(describe(loaded), is(describe(client)));
        assertThat(describe(loaded).stream().anyMatch(line -> line.contains("S0") || line.contains("A0")), is(false));
    }

    private Client saveAndLoad(Client client, ClientFileType type) throws IOException
    {
        var file = File.createTempFile("taxonomy", "." + type.getExtension(), folder.getRoot());
        var password = type.getFlags().contains(SaveFlag.ENCRYPTED) ? PASSWORD : null;

        ClientFactory.saveAs(client, file, password == null ? null : password.clone(), EnumSet.copyOf(type.getFlags()));
        return ClientFactory.load(file, password == null ? null : password.clone(), new NullProgressMonitor());
    }

    private static Client richClient()
    {
        var client = new Client();
        client.setBaseCurrency(CurrencyUnit.EUR);

        for (int ii = 0; ii < 3; ii++)
        {
            client.addAccount(new Account("A" + ii));
            client.addSecurity(new Security("S" + ii, CurrencyUnit.EUR));
        }

        for (var name : List.of("Regions", "Sectors"))
        {
            var taxonomy = new Taxonomy(name);
            taxonomy.setDimensions(new ArrayList<>(List.of("first", "second")));
            var root = new Classification(name + "-root", name);
            taxonomy.setRootNode(root);
            client.addTaxonomy(taxonomy);

            var parent = root;
            for (int level = 0; level < 3; level++)
            {
                var child = new Classification(parent, name + level, "Level " + level, "#12345" + level);
                child.setWeight(WEIGHTS[level + 3]);
                child.setRank(level);
                child.setKey("key" + level);
                child.setNote("note ä < > & " + level);
                child.setData("string", "value ü");
                child.setData("boolean", Boolean.TRUE);
                child.setData("int", level);
                parent.addChild(child);
                parent = child;

                var rank = 0;
                for (int ii = 0; ii < WEIGHTS.length; ii++)
                {
                    InvestmentVehicle vehicle = ii % 2 == 0 ? client.getSecurities().get(ii % 3)
                                    : client.getAccounts().get(ii % 3);
                    var assignment = vehicle instanceof Security s ? new Assignment(s, WEIGHTS[ii])
                                    : new Assignment((Account) vehicle, WEIGHTS[ii]);
                    assignment.setRank(rank++);
                    if (ii % 3 == 0)
                    {
                        assignment.setData("string", "text " + ii);
                        assignment.setData("boolean", Boolean.FALSE);
                        assignment.setData("int", Integer.MAX_VALUE);
                    }
                    child.addAssignment(assignment);
                }
            }
        }

        return client;
    }

    private static List<String> describe(Client client)
    {
        var answer = new ArrayList<String>();
        for (var taxonomy : client.getTaxonomies())
        {
            answer.add(taxonomy.getName() + " " + taxonomy.getDimensions());
            describe(taxonomy.getRoot(), "", answer);
        }
        return answer;
    }

    private static void describe(Classification c, String path, List<String> answer)
    {
        var id = path + "/" + c.getName();
        answer.add(String.join("|", id, c.getId(), String.valueOf(c.getColor()), String.valueOf(c.getKey()),
                        String.valueOf(c.getNote()), String.valueOf(c.getWeight()), String.valueOf(c.getRank()),
                        data(c::getData)));

        for (var assignment : c.getAssignments())
            answer.add(String.join("|", id, assignment.getInvestmentVehicle().getName(),
                            String.valueOf(assignment.getWeight()), String.valueOf(assignment.getRank()),
                            data(assignment::getData)));

        c.getChildren().forEach(child -> describe(child, id, answer));
    }

    private static String data(java.util.function.Function<String, Object> getter)
    {
        var map = new TreeMap<String, String>();
        for (var key : List.of("string", "boolean", "int"))
        {
            var value = getter.apply(key);
            if (value != null)
                map.put(key, value.getClass().getSimpleName() + ":" + value);
        }
        return map.toString();
    }
}
