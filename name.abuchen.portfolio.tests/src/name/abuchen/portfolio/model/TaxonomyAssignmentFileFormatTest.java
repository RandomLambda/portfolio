package name.abuchen.portfolio.model;

import static fileversions.FileHelper.find;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.junit.Test;

import name.abuchen.portfolio.model.Classification.Assignment;

/**
 * How taxonomy assignments are stored in files of version 70.
 */
@SuppressWarnings("nls")
public class TaxonomyAssignmentFileFormatTest
{
    private static final char[] PASSWORD = "123456".toCharArray();

    @Test
    public void testThatXmlFileKeepsAssignments() throws IOException
    {
        assertAssignments(load("client70.xml", null));
    }

    @Test
    public void testThatBinaryFileKeepsAssignments() throws IOException
    {
        assertAssignments(load("client70.binary.portfolio", null));
    }

    @Test
    public void testThatEncryptedFileKeepsAssignments() throws IOException
    {
        assertAssignments(load("client70.binary+pwd.portfolio", PASSWORD));
    }

    @Test
    public void testThatAssignmentIsWrittenWithoutAdditionalElements() throws IOException
    {
        var client = load("client70.xml", null);

        var file = File.createTempFile("assignment", ".xml");
        try
        {
            ClientFactory.saveAs(client, file, null, EnumSet.of(SaveFlag.XML));
            var xml = Files.readString(file.toPath(), StandardCharsets.UTF_8);

            var elements = new ArrayList<List<String>>();
            var assignments = Pattern.compile("<assignment>(.*?)</assignment>", Pattern.DOTALL).matcher(xml);
            while (assignments.find())
            {
                // the entries of <data> are not elements of the assignment
                var body = assignments.group(1).replaceAll("(?s)<data>.*</data>", "<data/>");
                elements.add(Pattern.compile("<([A-Za-z]+)").matcher(body).results().map(r -> r.group(1)).toList());
            }

            assertThat(elements, is(List.of( //
                            List.of("investmentVehicle", "weight", "rank", "data"), //
                            List.of("investmentVehicle", "weight", "rank"), //
                            List.of("investmentVehicle", "weight", "rank"))));
        }
        finally
        {
            Files.delete(file.toPath());
        }
    }

    private Client load(String name, char[] password) throws IOException
    {
        return ClientFactory.load(find(name), password, new NullProgressMonitor());
    }

    private void assertAssignments(Client client)
    {
        var taxonomy = client.getTaxonomies().stream().filter(t -> "Regions".equals(t.getName())).findFirst()
                        .orElseThrow();
        var europe = taxonomy.getClassificationById("europe").getAssignments();
        var america = taxonomy.getClassificationById("america").getAssignments();

        assertThat(europe.size(), is(2));
        assertThat(america.size(), is(1));

        assertAssignment(europe.get(0), client.getSecurities().get(0), 6000, 1);
        assertThat(europe.get(0).getData("note"), is("factsheet"));

        assertAssignment(europe.get(1), client.getAccounts().get(0), 2550, 2);
        assertAssignment(america.get(0), client.getSecurities().get(0), 3333, 3);
    }

    private void assertAssignment(Assignment assignment, InvestmentVehicle vehicle, int weight, int rank)
    {
        assertThat(assignment.getInvestmentVehicle(), is(vehicle));
        assertThat(assignment.getWeight(), is(weight));
        assertThat(assignment.getRank(), is(rank));
    }
}
