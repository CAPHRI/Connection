package weka.classifiers;

import java.util.ArrayList;
import java.util.List;

import weka.classifiers.bayes.BayesNet;
import weka.classifiers.bayes.net.estimate.SimpleEstimator;
import weka.core.Instance;
import weka.core.Instances;
import weka.estimators.Estimator;
import weka.classifiers.bayes.net.estimate.DiscreteEstimatorBayes;

public class ExpectationMaximization extends SimpleEstimator {
    private static final long serialVersionUID = 1L;

    private int maxIterations = 100;
    private double tolerance = 1e-6;

    public void setMaxIterations(int n) {
        maxIterations = n;
    }

    public void setTolerance(double t) {
        tolerance = t;
    }

    public int getMaxIterations() {
        return maxIterations;
    }

    public double getTolerance() {
        return tolerance;
    }

    private static class State {
        int[] values;
        double logProbability;

        State(int[] v, double p) {
            values = v;
            logProbability = p;
        }
    }

    @Override
    public void estimateCPTs(BayesNet bn) throws Exception {

        Instances data = bn.m_Instances;

        int n = data.numAttributes();

        if (data.numInstances() == 0) {
            throw new Exception("Empty training dataset.");
        }

        // All attributes must be nominal.
        for (int i = 0; i < n; i++) {
            if (!data.attribute(i).isNominal()) {
                throw new Exception(
                        "EMEstimator supports nominal attributes only.");
            }
        }

        if (getAlpha() <= 0) {
            throw new Exception(
                    "Alpha must be positive for initialization.");
        }

        // Initialize CPTs using a uniform Dirichlet prior.
        initCPTs(bn);

        // EM iterations
        for (int iteration = 0;
             iteration < maxIterations;
             iteration++) {

            // Save old CPT probabilities.
            double[][][] old = saveProbabilities(bn);

            // Expected sufficient statistics.
            double[][][] counts = new double[n][][];

            for (int i = 0; i < n; i++) {
                int parents = bn.getParentCardinality(i);
                int values = bn.getCardinality(i);

                counts[i] = new double[parents][values];
            }

            // E-step
            for (int r = 0; r < data.numInstances(); r++) {

                Instance instance = data.instance(r);

                List<State> states = new ArrayList<>();

                enumerate(
                        bn,
                        instance,
                        0,
                        new int[n],
                        states
                );

                if (states.isEmpty()) {
                    throw new Exception(
                            "No compatible assignment for instance " + r);
                }

                // Numerical stability: log-sum-exp normalization.
                double maxLog = Double.NEGATIVE_INFINITY;

                for (State s : states) {
                    maxLog = Math.max(
                            maxLog, s.logProbability);
                }

                double sum = 0.0;

                for (State s : states) {
                    sum += Math.exp(
                            s.logProbability - maxLog);
                }

                // Accumulate expected family counts.
                for (State s : states) {

                    double posterior =
                            Math.exp(s.logProbability - maxLog) / sum;

                    posterior *= instance.weight();

                    for (int i = 0; i < n; i++) {

                        int parentIndex =
                                getParentIndex(bn, i, s.values);

                        int value = s.values[i];

                        counts[i][parentIndex][value]
                                += posterior;
                    }
                }
            }

            // M-step: replace CPTs with expected counts.
            Estimator[][] distributions =
                    bn.getDistributions();

            for (int i = 0; i < n; i++) {

                int cardinality = bn.getCardinality(i);

                for (int j = 0;
                     j < bn.getParentCardinality(i);
                     j++) {

                    DiscreteEstimatorBayes estimator =
                            new DiscreteEstimatorBayes(
                                    cardinality, getAlpha());

                    for (int k = 0; k < cardinality; k++) {

                        estimator.addValue(
                                k, counts[i][j][k]);
                    }

                    distributions[i][j] = estimator;
                }
            }

            // Check convergence.
            double difference = 0.0;

            for (int i = 0; i < n; i++) {

                for (int j = 0;
                     j < bn.getParentCardinality(i);
                     j++) {

                    for (int k = 0;
                         k < bn.getCardinality(i);
                         k++) {

                        double current =
                                bn.getProbability(i, j, k);

                        difference = Math.max(
                                difference,
                                Math.abs(current - old[i][j][k])
                        );
                    }
                }
            }

            if (difference < tolerance) {
               break;
            }
        }
    }

    // Save all CPT probabilities.
    private double[][][] saveProbabilities(BayesNet bn) {

        int n = bn.m_Instances.numAttributes();

        double[][][] result = new double[n][][];

        for (int i = 0; i < n; i++) {

            int parents = bn.getParentCardinality(i);
            int values = bn.getCardinality(i);

            result[i] = new double[parents][values];

            for (int j = 0; j < parents; j++) {

                for (int k = 0; k < values; k++) {

                    result[i][j][k] =
                            bn.getProbability(i, j, k);
                }
            }
        }

        return result;
    }

    // Calculate the CPT parent configuration index.
    private int getParentIndex(
            BayesNet bn, int node, int[] values) {

        int index = 0;

        for (int p = 0;
             p < bn.getNrOfParents(node);
             p++) {

            int parent = bn.getParent(node, p);

            index = index *
                    bn.getCardinality(parent) +
                    values[parent];
        }

        return index;
    }

    // Enumerate all complete assignments compatible
    // with the observed values of an instance.
    private void enumerate(
            BayesNet bn,
            Instance instance,
            int node,
            int[] assignment,
            List<State> states) {

        int n = bn.m_Instances.numAttributes();

        if (node == n) {

            double logP = 0.0;

            for (int i = 0; i < n; i++) {

                int parentIndex =
                        getParentIndex(bn, i, assignment);

                double probability =
                        bn.getProbability(
                                i, parentIndex, assignment[i]);

                if (probability <= 0.0) {
                    return;
                }

                logP += Math.log(probability);
            }

            states.add(new State(
                    assignment.clone(), logP));

            return;
        }

        if (!instance.isMissing(node)) {

            assignment[node] =
                    (int) instance.value(node);

            enumerate(
                    bn, instance, node + 1,
                    assignment, states);

        } else {

            int cardinality =
                    bn.getCardinality(node);

            for (int v = 0; v < cardinality; v++) {

                assignment[node] = v;

                enumerate(
                        bn, instance, node + 1,
                        assignment, states);
            }
        }
    }
}


