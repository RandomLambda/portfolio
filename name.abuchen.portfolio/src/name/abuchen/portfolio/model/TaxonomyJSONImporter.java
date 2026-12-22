package name.abuchen.portfolio.model;

import java.io.IOException;
import java.io.Reader;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.MalformedJsonException;

import name.abuchen.portfolio.Messages;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.util.Pair;

public class TaxonomyJSONImporter
{
    public enum Operation
    {
        CREATE, UPDATE, DELETE, SKIPPED, WARNING, ERROR
    }

    public static class ChangeEntry
    {
        private final Class<?> target;
        private final Operation operation;
        private final String comment;

        public ChangeEntry(Class<?> target, Operation operation, String comment)
        {
            this.target = target;
            this.operation = operation;
            this.comment = comment;
        }

        public Class<?> getTarget()
        {
            return target;
        }

        public Operation getOperation()
        {
            return operation;
        }

        public String getComment()
        {
            return comment;
        }
    }

    /**
     * Result of the import operation.
     */
    public static class ImportResult
    {
        private final List<ChangeEntry> changes = new ArrayList<>();
        private final Set<Object> createdObjects = new HashSet<>();
        private final Set<Object> modifiedObjects = new HashSet<>();

        public List<ChangeEntry> getChanges()
        {
            return changes;
        }

        private void addChange(ChangeEntry entry)
        {
            changes.add(entry);
        }

        private void addCreatedObject(Object object)
        {
            createdObjects.add(object);
        }

        private void addModifiedObject(Object object)
        {
            modifiedObjects.add(object);
        }

        public int getCreatedObjects()
        {
            return createdObjects.size();
        }

        public int getModifiedObjects()
        {
            return modifiedObjects.size();
        }

        public boolean hasChanges()
        {
            return changes.stream().anyMatch(e -> e.operation == Operation.CREATE //
                            || e.operation == Operation.UPDATE //
                            || e.operation == Operation.DELETE);
        }

        public boolean isCreated(Object object)
        {
            return createdObjects.contains(object);
        }

        public boolean isModified(Object object)
        {
            return modifiedObjects.contains(object);
        }
    }

    /**
     * Tracks newly created keys and processed items.
     */
    private static class ImportProcessingState
    {
        /**
         * Keeps track of newly created classifications by their key.
         */
        private final Map<String, Classification> newKeys = new HashMap<>();

        private final Set<Classification> processedCategories = new HashSet<>();
        private final Set<InvestmentVehicle> processedInstruments = new HashSet<>();

        /**
         * Keeps track of processed categories in the order they were processed.
         */
        private final List<Classification> processedCategoriesInOrder = new ArrayList<>();
    }

    private static final String VALID_FROM = "validFrom"; //$NON-NLS-1$

    private final Client client;
    private final Taxonomy taxonomy;
    private final boolean preserveNameAndDescription;
    private final boolean pruneAbsentClassifications;

    private final Map<String, Classification> key2classification;

    public TaxonomyJSONImporter(Client client, Taxonomy taxonomy)
    {
        this(client, taxonomy, false, false);
    }

    public TaxonomyJSONImporter(Client client, Taxonomy taxonomy, boolean preserveNameAndDescription,
                    boolean pruneAbsentClassifications)
    {
        this.client = client;
        this.taxonomy = taxonomy;
        this.preserveNameAndDescription = preserveNameAndDescription;
        this.pruneAbsentClassifications = pruneAbsentClassifications;

        var keys = new HashMap<String, Classification>();
        this.taxonomy.foreach(new Taxonomy.Visitor()
        {
            @Override
            public void visit(Classification classification)
            {
                var key = classification.getKey();
                if (!key.isEmpty())
                    keys.put(key, classification);
            }
        });

        this.key2classification = Collections.unmodifiableMap(keys);
    }

    public ImportResult importTaxonomy(Reader reader) throws IOException
    {
        try
        {
            Gson gson = new Gson();
            Map<String, Object> jsonData = gson.fromJson(reader, new TypeToken<Map<String, Object>>()
            {
            }.getType());

            return importTaxonomy(jsonData);
        }
        catch (JsonParseException e)
        {
            if (e.getCause() instanceof MalformedJsonException mfe)
                throw mfe;
            else
                throw new IOException(e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    public ImportResult importTaxonomy(Map<String, Object> jsonData) throws IOException
    {
        if (jsonData == null)
            throw new IOException(MessageFormat.format(Messages.MsgJSONFormatInvalid, "null")); //$NON-NLS-1$

        try
        {
            var state = new ImportProcessingState();
            var result = new ImportResult();

            var name = (String) jsonData.get("name"); //$NON-NLS-1$
            updateNameIfNeeded(taxonomy.getRoot(), name, result);

            var color = (String) jsonData.get("color"); //$NON-NLS-1$
            updateColorIfNeeded(taxonomy.getRoot(), color, result);

            var categories = (List<Map<String, Object>>) jsonData.get("categories"); //$NON-NLS-1$
            var instruments = (List<Map<String, Object>>) jsonData.get("instruments"); //$NON-NLS-1$

            if (categories != null)
            {
                importCategories(categories, taxonomy.getRoot(), state, result);
            }

            if (instruments != null)
            {
                importInstruments(instruments, state, result);
            }

            if (pruneAbsentClassifications)
            {
                removeUnprocessedCategories(taxonomy.getRoot(), state, result);
                removeUnprocessedAssignments(state, result);
            }

            return result;
        }
        catch (ClassCastException e)
        {
            throw new IOException(MessageFormat.format(Messages.MsgJSONFormatInvalid, e.getMessage()), e);
        }
        catch (JsonParseException e)
        {
            if (e.getCause() instanceof MalformedJsonException mfe)
                throw mfe;
            else
                throw new IOException(e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private void importCategories(List<Map<String, Object>> categories, Classification parent,
                    ImportProcessingState state, ImportResult result)
    {
        for (var category : categories)
        {
            var name = (String) category.get("name"); //$NON-NLS-1$
            if (name == null || name.trim().isEmpty())
                continue;

            var key = (String) category.get("key"); //$NON-NLS-1$
            var description = (String) category.get("description"); //$NON-NLS-1$
            var color = (String) category.get("color"); //$NON-NLS-1$

            // first use the key to find the category
            var classification = findClassificationByKey(state, key);
            if (classification != null)
            {
                if (!Objects.equals(parent, classification.getParent()))
                {
                    // prevent that parent is moved under itself
                    var path = parent.getPathToRoot();
                    if (path.contains(classification))
                    {
                        result.addChange(new ChangeEntry(Classification.class, Operation.ERROR, MessageFormat.format(
                                        "Cannot move category ''{0}'' under itself", classification.getName()))); //$NON-NLS-1$
                        continue;
                    }

                    result.addModifiedObject(classification);
                    result.addChange(new ChangeEntry(Classification.class, Operation.UPDATE, MessageFormat.format(
                                    "Move category ''{0}'' to ''{1}''", classification.getName(), parent.getName()))); //$NON-NLS-1$

                    classification.getParent().getChildren().remove(classification);
                    parent.addChild(classification);
                    classification.setParent(parent);
                }
            }
            else
            {
                classification = findClassificationByName(parent, name);
            }

            if (classification != null)
            {
                // update properties of existing classification

                updateNameIfNeeded(classification, name, result);

                if (!preserveNameAndDescription && description != null && !description.equals(classification.getNote()))
                {
                    result.addModifiedObject(classification);
                    result.addChange(new ChangeEntry(Classification.class, Operation.UPDATE, MessageFormat
                                    .format("Update description for category ''{0}''", classification.getName()))); //$NON-NLS-1$

                    classification.setNote(description);
                }

                updateColorIfNeeded(classification, color, result);
            }
            else
            {
                // create new classification

                String id = UUID.randomUUID().toString();
                var newClassification = new Classification(parent, id, name);

                // assign a weight of 0 to the new category in order to not
                // destroy the existing sum of weights
                newClassification.setWeight(0);

                if (!parent.getChildren().isEmpty())
                {
                    // during dry-run, new classifications might not get a valid
                    // new rank. We ignore this here to keep the code simpler.
                    int topRank = parent.getChildren().stream().mapToInt(Classification::getRank).max().orElse(0);
                    newClassification.setRank(topRank + 1);
                }

                if (key != null && !key.trim().isEmpty())
                {
                    newClassification.setKey(key);

                    // track new classification key (cannot exist; otherwise
                    // findClassificationByKey would have found it)
                    state.newKeys.put(newClassification.getKey(), newClassification);
                }

                if (description != null && !description.trim().isEmpty())
                    newClassification.setNote(description);
                if (color != null && !color.trim().isEmpty())
                    newClassification.setColor(color);

                result.addCreatedObject(newClassification);
                result.addChange(new ChangeEntry(Classification.class, Operation.CREATE,
                                MessageFormat.format("Create new category ''{0}''", getPathString(newClassification)))); //$NON-NLS-1$

                parent.addChild(newClassification);

                classification = newClassification;
            }

            state.processedCategories.add(classification);
            state.processedCategoriesInOrder.add(classification);

            // process children
            var children = (List<Map<String, Object>>) category.get("children"); //$NON-NLS-1$
            if (children != null)
            {
                importCategories(children, classification, state, result);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void importInstruments(List<Map<String, Object>> instruments, ImportProcessingState state,
                    ImportResult result) throws IOException
    {
        var processedVehicles = new HashSet<InvestmentVehicle>();

        for (var instrument : instruments)
        {
            var identifiers = (Map<String, Object>) instrument.get("identifiers"); //$NON-NLS-1$
            if (identifiers == null)
                continue;

            // find the investment vehicle by identifiers
            var investmentVehicles = findInvestmentVehicle(identifiers);
            if (investmentVehicles.isEmpty())
            {
                var name = (String) identifiers.get("name"); //$NON-NLS-1$
                result.addChange(new ChangeEntry(InvestmentVehicle.class, Operation.SKIPPED,
                                MessageFormat.format("Instrument not found: {0}", name != null ? name : "unknown"))); //$NON-NLS-1$ //$NON-NLS-2$
                continue;
            }

            if (investmentVehicles.size() > 1)
            {
                var name = (String) identifiers.get("name"); //$NON-NLS-1$
                result.addChange(new ChangeEntry(InvestmentVehicle.class, Operation.WARNING,
                                MessageFormat.format("{0} instruments found with identifiers from JSON: {1}", //$NON-NLS-1$
                                                investmentVehicles.size(), name != null ? name : "unknown"))); //$NON-NLS-1$
            }

            try
            {
                for (var vehicle : investmentVehicles)
                {
                    var hasNotBeenMatchedBefore = processedVehicles.add(vehicle);
                    if (hasNotBeenMatchedBefore)
                    {
                        state.processedInstruments.add(vehicle);

                        importInstrument(instrument, vehicle, state, result);
                    }
                    else
                    {
                        result.addChange(new ChangeEntry(InvestmentVehicle.class, Operation.WARNING, MessageFormat
                                        .format("Ignoring assignment {0} because instrument was matched by another entry from the JSON already.", //$NON-NLS-1$
                                                        vehicle.getName())));
                    }
                }
            }
            catch (ClassCastException | DateTimeParseException e)
            {
                // happens if attributes cannot be cast to the expected type
                var name = (String) identifiers.get("name"); //$NON-NLS-1$
                throw new IOException(MessageFormat.format("Invalid data format for instrument {0}: {1}", //$NON-NLS-1$
                                name != null ? name : "unknown", e.getMessage()), e); //$NON-NLS-1$
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void importInstrument(Map<String, Object> instrument, InvestmentVehicle investmentVehicle,
                    ImportProcessingState state, ImportResult result)
    {
        // find all existing assignments to track assignments to be removed
        var existingAssignments = new HashMap<Classification, Classification.Assignment>();
        this.taxonomy.foreach(new Taxonomy.Visitor()
        {
            @Override
            public void visit(Classification classification, Classification.Assignment assignment)
            {
                if (investmentVehicle.equals(assignment.getInvestmentVehicle()))
                {
                    existingAssignments.put(classification, assignment);
                }
            }
        });

        var categories = (List<Map<String, Object>>) instrument.get("categories"); //$NON-NLS-1$
        if (categories == null)
            return;

        if (categories.stream().anyMatch(c -> c.get(VALID_FROM) != null))
        {
            importDatedWeights(categories, investmentVehicle, existingAssignments, state, result);
            return;
        }

        // track the accepted weights to prevent imports with a sum > 100% on
        // any date
        var accepted = new ArrayList<Assignment>();

        for (var category : categories)
        {
            var weight = (Double) category.get("weight"); //$NON-NLS-1$
            var history = parseHistory((List<Map<String, Object>>) category.get("history")); //$NON-NLS-1$

            var classification = findClassification(category, investmentVehicle, state, result);
            if (classification == null)
                continue;

            int weightValue = toWeight(weight);

            if (weightValue == 0 && history.isEmpty())
            {
                result.addChange(new ChangeEntry(Assignment.class, Operation.SKIPPED,
                                MessageFormat.format("Skipping assignment with weight {0} for {1} in {2}", weight, //$NON-NLS-1$
                                                investmentVehicle.getName(), getPathString(classification))));
                continue;
            }

            // the state of the assignment after the import
            var current = existingAssignments.get(classification);
            var target = current != null ? current.copyWith(investmentVehicle)
                            : new Classification.Assignment(investmentVehicle, weightValue);
            if (!history.isEmpty())
                target.setHistory(weightValue, history);
            else if (current != null)
                target.setWeight(weightValue);

            accepted.add(target);
            if (isOverAllocated(accepted))
            {
                accepted.remove(accepted.size() - 1);
                result.addChange(new ChangeEntry(Assignment.class, Operation.ERROR,
                                MessageFormat.format("Total weight exceeds 100% for {0} in {1}", //$NON-NLS-1$
                                                investmentVehicle.getName(), getPathString(classification))));
                continue;
            }

            // check if assignment already exists
            var existingAssignment = existingAssignments.remove(classification);

            if (existingAssignment != null)
                updateAssignment(existingAssignment, target, classification, result);
            else
                createAssignment(classification, target, result);
        }

        for (var entry : existingAssignments.entrySet())
            deleteAssignment(entry.getKey(), entry.getValue(), result);
    }

    /**
     * Appends weights that are valid from a date. The entries of one date are
     * the complete allocation from that date; earlier and later periods stay as
     * they are.
     */
    private void importDatedWeights(List<Map<String, Object>> categories, InvestmentVehicle investmentVehicle,
                    Map<Classification, Classification.Assignment> existingAssignments, ImportProcessingState state,
                    ImportResult result)
    {
        if (categories.stream().anyMatch(c -> c.get(VALID_FROM) == null))
        {
            result.addChange(new ChangeEntry(Assignment.class, Operation.ERROR, MessageFormat.format(
                            "Entries with and without validFrom are mixed for {0}", investmentVehicle.getName()))); //$NON-NLS-1$
            return;
        }

        var date2weights = new TreeMap<LocalDate, Map<Classification, Integer>>();
        for (var category : categories)
        {
            var date = parseDate((String) category.get(VALID_FROM));
            var classification = findClassification(category, investmentVehicle, state, result);
            if (classification != null)
                date2weights.computeIfAbsent(date, d -> new LinkedHashMap<>()).merge(classification,
                                toWeight((Double) category.get("weight")), Integer::sum); //$NON-NLS-1$
        }

        var timeline = WeightTimeline.of(taxonomy, investmentVehicle);
        var isNew = timeline.getColumns().isEmpty();

        date2weights.forEach((date, weights) -> {
            weights.keySet().forEach(timeline::addColumn);
            timeline.addRow(date);
            timeline.getColumns().forEach(c -> timeline.setWeight(c, date, weights.getOrDefault(c, 0)));
        });

        // without any earlier assignment the first weights apply to the past
        // too
        if (isNew && !date2weights.isEmpty())
        {
            var first = date2weights.firstKey();
            timeline.getColumns().forEach(
                            c -> timeline.setWeight(c, WeightTimeline.BEGINNING, timeline.getWeight(c, first)));
        }

        var overAllocation = timeline.getFirstOverAllocation();
        if (overAllocation.isPresent())
        {
            result.addChange(new ChangeEntry(Assignment.class, Operation.ERROR,
                            MessageFormat.format("Total weight exceeds 100% for {0} on {1}", //$NON-NLS-1$
                                            investmentVehicle.getName(),
                                            overAllocation.get().equals(WeightTimeline.BEGINNING)
                                                            ? date2weights.firstKey()
                                                            : overAllocation.get())));
            return;
        }

        for (var classification : timeline.getColumns())
        {
            var existing = existingAssignments.get(classification);

            if (!timeline.isHeld(classification))
            {
                if (existing != null)
                    deleteAssignment(classification, existing, result);
                continue;
            }

            var target = existing != null ? existing.copyWith(investmentVehicle)
                            : new Classification.Assignment(investmentVehicle);
            timeline.applyTo(classification, target);

            if (existing != null)
                updateAssignment(existing, target, classification, result);
            else
                createAssignment(classification, target, result);
        }
    }

    private Classification findClassification(Map<String, Object> category, InvestmentVehicle investmentVehicle,
                    ImportProcessingState state, ImportResult result)
    {
        var key = (String) category.get("key"); //$NON-NLS-1$
        @SuppressWarnings("unchecked")
        var path = (List<String>) category.get("path"); //$NON-NLS-1$

        Classification classification = null;

        if (key != null && !key.isEmpty())
        {
            classification = findClassificationByKey(state, key);
        }

        if (classification == null && path != null && !path.isEmpty())
        {
            classification = findClassificationByPath(path);
        }

        if (classification == null)
        {
            result.addChange(new ChangeEntry(Assignment.class, Operation.SKIPPED,
                            MessageFormat.format("Category not found for {0}", investmentVehicle.getName()))); //$NON-NLS-1$
        }

        return classification;
    }

    /* converts a weight from percentage to the internal format */
    private int toWeight(Double weight)
    {
        return weight == null ? Classification.ONE_HUNDRED_PERCENT
                        : Math.clamp((int) Math.round(weight * Values.Weight.factor()), 0,
                                        Classification.ONE_HUNDRED_PERCENT);
    }

    private List<DatedValues.Entry<Integer>> parseHistory(List<Map<String, Object>> history)
    {
        if (history == null)
            return List.of();

        return history.stream() //
                        .map(entry -> new DatedValues.Entry<>(parseDate((String) entry.get(VALID_FROM)),
                                        toWeight((Double) entry.get("weight")))) //$NON-NLS-1$
                        .toList();
    }

    private LocalDate parseDate(String date)
    {
        if (date == null)
            throw new DateTimeParseException("validFrom is missing", "", 0); //$NON-NLS-1$ //$NON-NLS-2$

        return LocalDate.parse(date);
    }

    private boolean isOverAllocated(List<Assignment> assignments)
    {
        var columns = new LinkedHashMap<Integer, Assignment>();
        assignments.forEach(a -> columns.put(columns.size(), a));
        return WeightTimeline.of(columns).getFirstOverAllocation().isPresent();
    }

    private void updateAssignment(Assignment existing, Assignment target, Classification classification,
                    ImportResult result)
    {
        if (existing.getInitialWeight() == target.getInitialWeight()
                        && existing.getHistory().equals(target.getHistory()))
            return;

        result.addModifiedObject(existing);
        result.addChange(new ChangeEntry(Assignment.class, Operation.UPDATE,
                        MessageFormat.format("Updated weight {0} for {1} in {2}", describeWeight(target), //$NON-NLS-1$
                                        existing.getInvestmentVehicle().getName(), getPathString(classification))));

        existing.setHistory(target.getInitialWeight(), target.getHistory());
    }

    private void createAssignment(Classification classification, Assignment newAssignment, ImportResult result)
    {
        // during dry-run, new assignments might not get a valid new rank
        // because previous assignments have not been added. We ignore this
        // here to keep the code simpler.
        int topRank = classification.getAssignments().stream().mapToInt(Assignment::getRank).max().orElse(0);
        newAssignment.setRank(topRank + 1);

        result.addCreatedObject(newAssignment);
        result.addChange(new ChangeEntry(Assignment.class, Operation.CREATE,
                        MessageFormat.format("Created assignment with weight {0} for {1} in {2}", //$NON-NLS-1$
                                        describeWeight(newAssignment), newAssignment.getInvestmentVehicle().getName(),
                                        getPathString(classification))));

        classification.addAssignment(newAssignment);
    }

    private void deleteAssignment(Classification classification, Assignment assignment, ImportResult result)
    {
        result.addChange(new ChangeEntry(Assignment.class, Operation.DELETE,
                        MessageFormat.format("Deleted assignment with weight {0} for {1} in {2}", //$NON-NLS-1$
                                        describeWeight(assignment), assignment.getInvestmentVehicle().getName(),
                                        getPathString(classification))));

        classification.removeAssignment(assignment);
    }

    /* today's weight, followed by the changes if it varies over time */
    private String describeWeight(Assignment assignment)
    {
        var weight = Values.WeightPercent.format(assignment.getWeight());
        if (!assignment.hasHistory())
            return weight;

        return weight + assignment.getHistory().stream() //
                        .map(e -> e.validFrom() + ": " + Values.WeightPercent.format(e.value())) //$NON-NLS-1$
                        .collect(Collectors.joining(", ", " (" //$NON-NLS-1$ //$NON-NLS-2$
                                        + Values.WeightPercent.format(assignment.getInitialWeight()) + "; ", ")")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Remove categories not processed and reorder to match JSON
     */
    private void removeUnprocessedCategories(Classification parent, ImportProcessingState state, ImportResult result)
    {
        // First, recursively process all children
        for (var child : new ArrayList<>(parent.getChildren()))
        {
            removeUnprocessedCategories(child, state, result);
        }

        // Remove unprocessed children
        var childrenToRemove = new ArrayList<Classification>();
        for (var child : parent.getChildren())
        {
            if (!state.processedCategories.contains(child))
            {
                childrenToRemove.add(child);
            }
        }

        for (var child : childrenToRemove)
        {
            parent.getChildren().remove(child);
            result.addChange(new ChangeEntry(Classification.class, Operation.DELETE,
                            MessageFormat.format("Remove category ''{0}'' not present in JSON", child.getName()))); //$NON-NLS-1$
        }

        // retrieve the children in the order they were processed
        var childrenOfThisParent = new ArrayList<Classification>();
        for (var processedCategory : state.processedCategoriesInOrder)
        {
            if (processedCategory.getParent() == parent)
            {
                childrenOfThisParent.add(processedCategory);
            }
        }

        // rebuild children list in JSON order
        parent.getChildren().clear();
        for (int ii = 0; ii < childrenOfThisParent.size(); ii++)
        {
            var child = childrenOfThisParent.get(ii);
            child.setParent(parent);
            child.setRank(ii);
            parent.addChild(child);
        }
    }

    /**
     * Remove assignments for instruments not processed
     */
    private void removeUnprocessedAssignments(ImportProcessingState state, ImportResult result)
    {
        var allAssignmentsToRemove = new ArrayList<Pair<Classification, Classification.Assignment>>();
        this.taxonomy.foreach(new Taxonomy.Visitor()
        {
            @Override
            public void visit(Classification classification, Classification.Assignment assignment)
            {
                if (!state.processedInstruments.contains(assignment.getInvestmentVehicle()))
                {
                    allAssignmentsToRemove.add(new Pair<>(classification, assignment));
                }
            }
        });

        for (var pair : allAssignmentsToRemove)
        {
            var classification = pair.getLeft();
            var assignment = pair.getRight();

            result.addChange(new ChangeEntry(Assignment.class, Operation.DELETE,
                            MessageFormat.format("Deleted assignment with weight {0} for {1} in {2} (not in JSON)", //$NON-NLS-1$
                                            Values.WeightPercent.format(assignment.getWeight()),
                                            assignment.getInvestmentVehicle().getName(),
                                            getPathString(classification))));
            classification.removeAssignment(assignment);
        }
    }

    /**
     * Finds the classification by the given name in the parent.
     */
    private Classification findClassificationByName(Classification parent, String name)
    {
        for (var child : parent.getChildren())
        {
            if (name.equals(child.getName()))
                return child;
        }

        return null;
    }

    /**
     * Finds the classification by the given key - including newly created
     * classifications.
     */
    private Classification findClassificationByKey(ImportProcessingState state, String key)
    {
        if (key == null || key.isEmpty())
            return null;

        var classification = key2classification.get(key);
        if (classification != null)
            return classification;

        return state.newKeys.get(key);
    }

    /**
     * Attempts to find the classification by the given path - including newly
     * created classifications.
     */
    private Classification findClassificationByPath(List<String> path)
    {
        var current = taxonomy.getRoot();

        for (String segment : path)
        {
            var child = findClassificationByName(current, segment);
            if (child == null)
                return null;
            current = child;
        }

        return current;
    }

    private List<InvestmentVehicle> findInvestmentVehicle(Map<String, Object> identifiers)
    {
        var name = (String) identifiers.get("name"); //$NON-NLS-1$
        var isin = (String) identifiers.get("isin"); //$NON-NLS-1$
        var wkn = (String) identifiers.get("wkn"); //$NON-NLS-1$
        var ticker = (String) identifiers.get("ticker"); //$NON-NLS-1$

        if (isin != null && !isin.trim().isEmpty())
        {
            var securities = client.getSecurities().stream().filter(s -> isin.equals(s.getIsin()))
                            .map(s -> (InvestmentVehicle) s).toList();
            if (!securities.isEmpty())
                return securities;
        }

        if (ticker != null && !ticker.trim().isEmpty())
        {
            var securities = client.getSecurities().stream().filter(s -> ticker.equals(s.getTickerSymbol()))
                            .map(s -> (InvestmentVehicle) s).toList();
            if (!securities.isEmpty())
                return securities;
        }

        if (wkn != null && !wkn.trim().isEmpty())
        {
            var securities = client.getSecurities().stream().filter(s -> wkn.equals(s.getWkn()))
                            .map(s -> (InvestmentVehicle) s).toList();
            if (!securities.isEmpty())
                return securities;
        }

        if (name != null && !name.trim().isEmpty())
        {
            var securities = client.getSecurities().stream().filter(s -> name.equals(s.getName()))
                            .map(s -> (InvestmentVehicle) s).toList();
            if (!securities.isEmpty())
                return securities;

            // also check accounts
            var accounts = client.getAccounts().stream().filter(a -> name.equals(a.getName()))
                            .map(s -> (InvestmentVehicle) s).toList();
            if (!accounts.isEmpty())
                return accounts;
        }

        return Collections.emptyList();
    }

    private void updateNameIfNeeded(Classification classification, String newName, ImportResult result)
    {
        if (!preserveNameAndDescription && newName != null && !newName.equals(classification.getName()))
        {
            result.addModifiedObject(classification);
            result.addChange(new ChangeEntry(Classification.class, Operation.UPDATE, MessageFormat
                            .format("Update name for category ''{0}'' to ''{1}''", classification.getName(), newName))); //$NON-NLS-1$
            classification.setName(newName);
        }
    }

    private void updateColorIfNeeded(Classification classification, String newColor, ImportResult result)
    {
        if (!preserveNameAndDescription && newColor != null && !newColor.equals(classification.getColor()))
        {
            result.addModifiedObject(classification);
            result.addChange(new ChangeEntry(Classification.class, Operation.UPDATE,
                            MessageFormat.format("Update color for category ''{0}''", classification.getName()))); //$NON-NLS-1$
            classification.setColor(newColor);
        }
    }

    private String getPathString(Classification classification)
    {
        return classification.getPathToRoot().stream().skip(1).map(Classification::getName)
                        .collect(Collectors.joining(" / ")); //$NON-NLS-1$
    }
}
