package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

import name.abuchen.portfolio.money.CurrencyUnit;

@SuppressWarnings("nls")
@RunWith(Parameterized.class)
public class TaxonomyWeightHistoryFileFormatTest
{
    private static final List<DatedValues.Entry<Integer>> CHANGES = List.of(
                    new DatedValues.Entry<>(LocalDate.of(2020, 8, 1), 5300),
                    new DatedValues.Entry<>(LocalDate.of(2024, 1, 1), 0));

    @Parameters(name = "{0}")
    public static Iterable<Object[]> formats()
    {
        return List.of(new Object[][] { //
                        { "xml", EnumSet.of(SaveFlag.XML) }, //
                        { "xml with ids", EnumSet.of(SaveFlag.XML, SaveFlag.ID_REFERENCES) }, //
                        { "binary", EnumSet.of(SaveFlag.BINARY, SaveFlag.COMPRESSED) } });
    }

    @Parameter(0)
    public String name;

    @Parameter(1)
    public EnumSet<SaveFlag> flags;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private Client client()
    {
        var client = new Client();
        var security = new Security("ETF", CurrencyUnit.EUR);
        client.addSecurity(security);

        var taxonomy = new Taxonomy("T");
        var root = new Classification("root", "Root");
        taxonomy.setRootNode(root);
        client.addTaxonomy(taxonomy);

        var changing = new Classification.Assignment(security, 6000);
        changing.setHistory(6000, CHANGES);
        root.addAssignment(changing);
        root.addAssignment(new Classification.Assignment(security, 100));

        return client;
    }

    private Client saveAndLoad(Client client) throws IOException
    {
        File file = folder.newFile();
        ClientFactory.saveAs(client, file, null, flags);
        return ClientFactory.load(file, null, new org.eclipse.core.runtime.NullProgressMonitor());
    }

    @Test
    public void historySurvivesSaveAndLoad() throws IOException
    {
        var loaded = saveAndLoad(saveAndLoad(client()));

        var assignments = loaded.getTaxonomies().get(0).getRoot().getAssignments();

        assertThat(assignments.get(0).getInitialWeight(), is(6000));
        assertThat(assignments.get(0).getHistory(), is(CHANGES));
        assertThat(assignments.get(1).hasHistory(), is(false));
        assertThat(loaded.getVersion(), is(Client.CURRENT_VERSION));
    }

    @Test
    public void filesWithoutHistoryDoNotMentionIt() throws IOException
    {
        if (flags.contains(SaveFlag.BINARY))
            return;

        var client = client();
        client.getTaxonomies().get(0).getRoot().getAssignments().get(0).setHistory(6000, List.of());

        File file = folder.newFile();
        ClientFactory.saveAs(client, file, null, flags);
        var xml = Files.readString(file.toPath(), StandardCharsets.UTF_8);

        assertThat(xml, not(containsString("<history")));
    }

    @Test
    public void xmlWritesOneElementPerChange() throws IOException
    {
        if (flags.contains(SaveFlag.BINARY))
            return;

        File file = folder.newFile();
        ClientFactory.saveAs(client(), file, null, flags);
        var xml = Files.readString(file.toPath(), StandardCharsets.UTF_8).replaceAll(">\\s+<", "><");

        assertThat(xml, containsString("<entry validFrom=\"2020-08-01\"><int>5300</int></entry>"));
    }
}
