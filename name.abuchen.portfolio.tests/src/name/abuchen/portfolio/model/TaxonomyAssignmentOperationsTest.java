package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.CoreMatchers.sameInstance;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;

import java.io.File;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.money.CurrencyUnit;

/**
 * Operations that copy, merge or delete assignments.
 */
@SuppressWarnings("nls")
public class TaxonomyAssignmentOperationsTest
{
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final Security security = new Security("S", CurrencyUnit.EUR);
    private final Security other = new Security("O", CurrencyUnit.EUR);

    private Assignment assignment(Security vehicle, int weight)
    {
        var assignment = new Assignment(vehicle, weight);
        assignment.setRank(7);
        assignment.setData("key", "value");
        return assignment;
    }

    @Test
    public void testThatCopyWithTakesOverEverythingButTheVehicle()
    {
        var original = assignment(security, 1234);

        var copy = original.copyWith(other);

        assertThat(copy.getInvestmentVehicle(), is(other));
        assertThat(copy.getWeight(), is(1234));
        assertThat(copy.getRank(), is(7));
        assertThat(copy.getData("key"), is("value"));

        copy.setWeight(1);
        copy.setData("key", "changed");
        assertThat(original.getWeight(), is(1234));
        assertThat(original.getData("key"), is("value"));
    }

    @Test
    public void testThatCopiedClassificationsAreIndependent()
    {
        var root = new Classification("root", "Root");
        var child = new Classification(root, "child", "Child");
        root.addChild(child);
        child.addAssignment(assignment(security, 1234));

        var copy = root.copy();
        var copied = copy.getChildren().get(0).getAssignments().get(0);

        assertThat(copied.getWeight(), is(1234));
        assertThat(copied.getData("key"), is("value"));

        copied.setWeight(1);
        copied.setData("key", "changed");
        assertThat(child.getAssignments().get(0).getWeight(), is(1234));
        assertThat(child.getAssignments().get(0).getData("key"), is("value"));
    }

    @Test
    public void testThatFlattenMergesPartialWeightsAndDropsRankAndData()
    {
        var root = new Classification("root", "Root");
        var child = new Classification(root, "child", "Child");
        root.addChild(child);
        var first = assignment(security, 2000);
        var second = assignment(security, 3000);
        var full = assignment(other, 10000);
        root.addAssignment(first);
        child.addAssignment(second);
        child.addAssignment(full);

        var flat = root.flattenAssignments().getAssignments();

        assertThat(flat.size(), is(2));

        var merged = flat.stream().filter(a -> a.getInvestmentVehicle() == security).findFirst().orElseThrow();
        assertThat(merged.getWeight(), is(5000));
        assertThat(merged.getRank(), is(0));
        assertThat(merged.getData("key"), is(nullValue()));

        var kept = flat.stream().filter(a -> a.getInvestmentVehicle() == other).findFirst().orElseThrow();
        assertThat(kept, is(sameInstance(full)));

        // the source is not modified
        assertThat(first.getWeight(), is(2000));
        assertThat(second.getWeight(), is(3000));
    }

    @Test
    public void testThatRemovingASecurityRemovesAllItsAssignments()
    {
        var client = new Client();
        client.addSecurity(security);
        client.addSecurity(other);

        var taxonomy = new Taxonomy("T");
        var root = new Classification("root", "Root");
        taxonomy.setRootNode(root);
        client.addTaxonomy(taxonomy);

        root.addAssignment(assignment(security, 100));
        root.addAssignment(assignment(security, 200));
        root.addAssignment(assignment(other, 300));

        client.removeSecurity(security);

        assertThat(root.getAssignments().stream().map(Assignment::getWeight).toList(), is(List.of(300)));
    }

    @Test
    public void testThatBinaryFilesRejectOtherDataTypes() throws IOException
    {
        // binary files know only strings, booleans and integers
        var client = new Client();
        client.addSecurity(security);

        var taxonomy = new Taxonomy("T");
        var root = new Classification("root", "Root");
        taxonomy.setRootNode(root);
        client.addTaxonomy(taxonomy);

        var assignment = new Assignment(security);
        assignment.setData("history", Long.valueOf(1));
        root.addAssignment(assignment);

        var file = folder.newFile();

        assertThrows(UnsupportedOperationException.class, () -> ClientFactory.saveAs(client, (File) file, null,
                        EnumSet.of(SaveFlag.BINARY, SaveFlag.COMPRESSED)));
    }
}
