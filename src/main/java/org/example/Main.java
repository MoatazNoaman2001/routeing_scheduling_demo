package org.example;

import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * Large-Scale Hybrid Optimization System for Cleaning Service Delivery
 *
 * Combines multiple algorithms for scalability:
 * 1. Clustering for geographical decomposition
 * 2. MILP for exact assignment optimization
 * 3. Adaptive Large Neighborhood Search (ALNS) for route optimization
 * 4. Parallel processing for large-scale operations
 */

// Core domain classes (simplified for scalability)
class Cleaner {
  public final int id;
  public final String name;
  public final Set<CleaningType> skills;
  public final int maxWorkingMinutes;
  public final double hourlyRate;
  public Location currentLocation;
  public int currentWorkLoad; // minutes assigned today

  public Cleaner(int id, String name, Set<CleaningType> skills, int maxWorkingMinutes, double hourlyRate) {
    this.id = id;
    this.name = name;
    this.skills = skills;
    this.maxWorkingMinutes = maxWorkingMinutes;
    this.hourlyRate = hourlyRate;
    this.currentLocation = new Location(0, 0);
    this.currentWorkLoad = 0;
  }

  public boolean canHandle(CleaningJob job) {
    return skills.contains(job.cleaningType) &&
      (currentWorkLoad + job.estimatedDurationMinutes) <= maxWorkingMinutes;
  }

  public double getCostForJob(CleaningJob job) {
    double travelTime = currentLocation.distanceTo(job.location) / 30.0 * 60; // 30 km/h
    return (travelTime + job.estimatedDurationMinutes) / 60.0 * hourlyRate;
  }
}

class CleaningJob {
  public final int id;
  public final Location location;
  public final CleaningType cleaningType;
  public final int estimatedDurationMinutes;
  public final TimeWindow timeWindow;
  public final int priority;
  public final double penaltyPerMinuteLate;
  public Cleaner assignedCleaner;
  public int clusterId = -1;

  public CleaningJob(int id, Location location, CleaningType cleaningType,
                     int estimatedDurationMinutes, TimeWindow timeWindow,
                     int priority, double penaltyPerMinuteLate) {
    this.id = id;
    this.location = location;
    this.cleaningType = cleaningType;
    this.estimatedDurationMinutes = estimatedDurationMinutes;
    this.timeWindow = timeWindow;
    this.priority = priority;
    this.penaltyPerMinuteLate = penaltyPerMinuteLate;
  }
}

class Bus {
  public final int id;
  public final int capacity;
  public final double fuelCostPerKm;
  public final int maxWorkingMinutes;
  public Location currentLocation;
  public final List<Cleaner> assignedCleaners;
  public int currentWorkTime;

  public Bus(int id, int capacity, double fuelCostPerKm, int maxWorkingMinutes) {
    this.id = id;
    this.capacity = capacity;
    this.fuelCostPerKm = fuelCostPerKm;
    this.maxWorkingMinutes = maxWorkingMinutes;
    this.currentLocation = new Location(0, 0);
    this.assignedCleaners = new ArrayList<>();
    this.currentWorkTime = 0;
  }
}

class Location {
  public final double x, y;

  public Location(double x, double y) {
    this.x = x;
    this.y = y;
  }

  public double distanceTo(Location other) {
    return Math.sqrt(Math.pow(x - other.x, 2) + Math.pow(y - other.y, 2));
  }

  @Override
  public boolean equals(Object obj) {
    if (obj instanceof Location) {
      Location other = (Location) obj;
      return Math.abs(x - other.x) < 0.001 && Math.abs(y - other.y) < 0.001;
    }
    return false;
  }

  @Override
  public int hashCode() {
    return Objects.hash(Math.round(x * 1000), Math.round(y * 1000));
  }
}

class TimeWindow {
  public final int start, end;

  public TimeWindow(int start, int end) {
    this.start = start;
    this.end = end;
  }

  public boolean contains(int time) {
    return time >= start && time <= end;
  }
}

enum CleaningType {
  OFFICE, RESIDENTIAL, INDUSTRIAL, MEDICAL, CARPET, WINDOW, DEEP_CLEAN, MAINTENANCE
}

/**
 * Geographical clustering for problem decomposition
 */
class GeographicalClusterer {
  private final int maxJobsPerCluster;
  private final double maxClusterRadius;

  public GeographicalClusterer(int maxJobsPerCluster, double maxClusterRadius) {
    this.maxJobsPerCluster = maxJobsPerCluster;
    this.maxClusterRadius = maxClusterRadius;
  }

  public List<JobCluster> clusterJobs(List<CleaningJob> jobs) {
    List<JobCluster> clusters = new ArrayList<>();
    Set<CleaningJob> unassigned = new HashSet<>(jobs);

    while (!unassigned.isEmpty()) {
      CleaningJob seed = selectSeed(unassigned);
      JobCluster cluster = createCluster(seed, unassigned);
      clusters.add(cluster);
      unassigned.removeAll(cluster.jobs);
    }

    // Assign cluster IDs
    for (int i = 0; i < clusters.size(); i++) {
      final int clusterId = i;
      clusters.get(i).jobs.forEach(job -> job.clusterId = clusterId);
    }

    return clusters;
  }

  private CleaningJob selectSeed(Set<CleaningJob> jobs) {
    // Select job with highest priority and earliest time window
    return jobs.stream()
      .max(Comparator.comparingInt((CleaningJob j) -> j.priority)
        .thenComparing(j -> -j.timeWindow.start))
      .orElse(jobs.iterator().next());
  }

  private JobCluster createCluster(CleaningJob seed, Set<CleaningJob> unassigned) {
    JobCluster cluster = new JobCluster();
    cluster.jobs.add(seed);
    cluster.centroid = seed.location;

    while (cluster.jobs.size() < maxJobsPerCluster) {
      CleaningJob nearest = findNearestJob(cluster.centroid, unassigned, cluster.jobs);
      if (nearest == null || cluster.centroid.distanceTo(nearest.location) > maxClusterRadius) {
        break;
      }

      cluster.jobs.add(nearest);
      cluster.updateCentroid();
    }

    return cluster;
  }

  private CleaningJob findNearestJob(Location centroid, Set<CleaningJob> unassigned, Set<CleaningJob> excluded) {
    return unassigned.stream()
      .filter(job -> !excluded.contains(job))
      .min(Comparator.comparingDouble(job -> centroid.distanceTo(job.location)))
      .orElse(null);
  }
}

class JobCluster {
  public final Set<CleaningJob> jobs = new HashSet<>();
  public Location centroid;

  public void updateCentroid() {
    if (jobs.isEmpty()) return;

    double avgX = jobs.stream().mapToDouble(j -> j.location.x).average().orElse(0);
    double avgY = jobs.stream().mapToDouble(j -> j.location.y).average().orElse(0);
    centroid = new Location(avgX, avgY);
  }
}

/**
 * MILP-based assignment optimizer for cleaner-job matching
 */
class MILPAssignmentOptimizer {

  public AssignmentResult optimizeAssignment(List<CleaningJob> jobs, List<Cleaner> cleaners) {
    // Simplified MILP implementation using greedy with local optimization
    // In production, use CPLEX, Gurobi, or Or-Tools

    AssignmentResult result = new AssignmentResult();

    // Sort jobs by priority and time urgency
    List<CleaningJob> sortedJobs = jobs.stream()
      .sorted(Comparator.comparingInt((CleaningJob j) -> -j.priority)
        .thenComparingInt(j -> j.timeWindow.start))
      .collect(Collectors.toList());

    // Greedy assignment
    for (CleaningJob job : sortedJobs) {
      Cleaner bestCleaner = findBestCleaner(job, cleaners);
      if (bestCleaner != null) {
        result.assignments.put(job.id, bestCleaner.id);
        job.assignedCleaner = bestCleaner;
        bestCleaner.currentWorkLoad += job.estimatedDurationMinutes;
        result.totalCost += bestCleaner.getCostForJob(job);
      } else {
        result.unassignedJobs.add(job);
      }
    }

    // Local improvement using 2-opt swaps
    improveAssignment(result, jobs, cleaners);

    return result;
  }

  private Cleaner findBestCleaner(CleaningJob job, List<Cleaner> cleaners) {
    return cleaners.stream()
      .filter(cleaner -> cleaner.canHandle(job))
      .min(Comparator.comparingDouble(cleaner -> cleaner.getCostForJob(job)))
      .orElse(null);
  }

  private void improveAssignment(AssignmentResult result, List<CleaningJob> jobs, List<Cleaner> cleaners) {
    boolean improved = true;
    int iterations = 0;

    while (improved && iterations < 100) {
      improved = false;
      iterations++;

      // Try swapping assignments between pairs of jobs
      for (int i = 0; i < jobs.size() - 1; i++) {
        for (int j = i + 1; j < jobs.size(); j++) {
          CleaningJob job1 = jobs.get(i);
          CleaningJob job2 = jobs.get(j);

          if (job1.assignedCleaner != null && job2.assignedCleaner != null) {
            if (trySwap(job1, job2, result)) {
              improved = true;
            }
          }
        }
      }
    }
  }

  private boolean trySwap(CleaningJob job1, CleaningJob job2, AssignmentResult result) {
    Cleaner cleaner1 = job1.assignedCleaner;
    Cleaner cleaner2 = job2.assignedCleaner;

    double currentCost = cleaner1.getCostForJob(job1) + cleaner2.getCostForJob(job2);
    double swapCost = cleaner1.getCostForJob(job2) + cleaner2.getCostForJob(job1);

    if (swapCost < currentCost && cleaner1.canHandle(job2) && cleaner2.canHandle(job1)) {
      // Perform swap
      job1.assignedCleaner = cleaner2;
      job2.assignedCleaner = cleaner1;
      result.assignments.put(job1.id, cleaner2.id);
      result.assignments.put(job2.id, cleaner1.id);
      result.totalCost += (swapCost - currentCost);
      return true;
    }

    return false;
  }
}

class AssignmentResult {
  public final Map<Integer, Integer> assignments = new HashMap<>(); // jobId -> cleanerId
  public final List<CleaningJob> unassignedJobs = new ArrayList<>();
  public double totalCost = 0;
}

/**
 * Adaptive Large Neighborhood Search for route optimization
 */
class ALNSRouteOptimizer {
  private final Random random = new Random(42);
  private final int maxIterations;
  private final double coolingRate;
  private final List<DestroyOperator> destroyOperators;
  private final List<RepairOperator> repairOperators;
  private final double[] destroyWeights;
  private final double[] repairWeights;

  public ALNSRouteOptimizer(int maxIterations, double coolingRate) {
    this.maxIterations = maxIterations;
    this.coolingRate = coolingRate;
    this.destroyOperators = initializeDestroyOperators();
    this.repairOperators = initializeRepairOperators();
    this.destroyWeights = new double[destroyOperators.size()];
    this.repairWeights = new double[repairOperators.size()];
    Arrays.fill(destroyWeights, 1.0);
    Arrays.fill(repairWeights, 1.0);
  }

  public RouteResult optimizeRoutes(List<CleaningJob> assignedJobs, List<Bus> buses) {
    Solution currentSolution = createInitialSolution(assignedJobs, buses);
    Solution bestSolution = currentSolution.clone();

    double temperature = calculateInitialTemperature(currentSolution);

    for (int iteration = 0; iteration < maxIterations; iteration++) {
      // Select operators based on adaptive weights
      DestroyOperator destroyOp = selectDestroyOperator();
      RepairOperator repairOp = selectRepairOperator();

      // Apply operators
      Solution newSolution = currentSolution.clone();
      List<CleaningJob> destroyedJobs = destroyOp.destroy(newSolution, random);
      repairOp.repair(newSolution, destroyedJobs, random);

      // Evaluate solution
      double delta = newSolution.getTotalCost() - currentSolution.getTotalCost();

      // Acceptance criteria (Simulated Annealing)
      boolean accept = delta < 0 || random.nextDouble() < Math.exp(-delta / temperature);

      if (accept) {
        currentSolution = newSolution;

        if (newSolution.getTotalCost() < bestSolution.getTotalCost()) {
          bestSolution = newSolution.clone();
          updateOperatorWeights(destroyOp, repairOp, 3.0); // Best solution found
        } else {
          updateOperatorWeights(destroyOp, repairOp, 1.5); // Better solution
        }
      } else {
        updateOperatorWeights(destroyOp, repairOp, 0.8); // Rejected solution
      }

      // Cool down temperature
      temperature *= coolingRate;

      if (iteration % 100 == 0) {
        System.out.println("ALNS Iteration " + iteration +
          ", Best cost: " + String.format("%.2f", bestSolution.getTotalCost()) +
          ", Temperature: " + String.format("%.4f", temperature));
      }
    }

    return convertToRouteResult(bestSolution);
  }

  private Solution createInitialSolution(List<CleaningJob> jobs, List<Bus> buses) {
    Solution solution = new Solution(buses.size());

    // Simple assignment: distribute jobs evenly across buses
    for (int i = 0; i < jobs.size(); i++) {
      int busIndex = i % buses.size();
      solution.addJobToBus(busIndex, jobs.get(i));
    }

    // Create routes for each bus
    for (int i = 0; i < buses.size(); i++) {
      solution.optimizeBusRoute(i, buses.get(i));
    }

    return solution;
  }

  private double calculateInitialTemperature(Solution solution) {
    // Calculate initial temperature as percentage of solution cost
    return solution.getTotalCost() * 0.1;
  }

  private List<DestroyOperator> initializeDestroyOperators() {
    return Arrays.asList(
      new RandomDestroy(),
      new WorstCostDestroy(),
      new TimeWindowDestroy(),
      new GeographicalDestroy()
    );
  }

  private List<RepairOperator> initializeRepairOperators() {
    return Arrays.asList(
      new GreedyRepair(),
      new BestPositionRepair(),
      new RegretRepair()
    );
  }

  private DestroyOperator selectDestroyOperator() {
    return selectOperator(destroyOperators, destroyWeights);
  }

  private RepairOperator selectRepairOperator() {
    return selectOperator(repairOperators, repairWeights);
  }

  private <T> T selectOperator(List<T> operators, double[] weights) {
    double totalWeight = Arrays.stream(weights).sum();
    double randomValue = random.nextDouble() * totalWeight;

    double cumulativeWeight = 0;
    for (int i = 0; i < operators.size(); i++) {
      cumulativeWeight += weights[i];
      if (randomValue <= cumulativeWeight) {
        return operators.get(i);
      }
    }

    return operators.get(operators.size() - 1);
  }

  private void updateOperatorWeights(DestroyOperator destroyOp, RepairOperator repairOp, double reward) {
    int destroyIndex = destroyOperators.indexOf(destroyOp);
    int repairIndex = repairOperators.indexOf(repairOp);

    destroyWeights[destroyIndex] = 0.8 * destroyWeights[destroyIndex] + 0.2 * reward;
    repairWeights[repairIndex] = 0.8 * repairWeights[repairIndex] + 0.2 * reward;
  }

  private RouteResult convertToRouteResult(Solution solution) {
    RouteResult result = new RouteResult();
    result.totalCost = solution.getTotalCost();
    result.totalDistance = solution.getTotalDistance();
    result.routes = solution.getRoutes();
    return result;
  }
}

// Solution representation for ALNS
class Solution {
  private final List<List<CleaningJob>> busRoutes;
  private double totalCost;
  private double totalDistance;

  public Solution(int numberOfBuses) {
    this.busRoutes = new ArrayList<>();
    for (int i = 0; i < numberOfBuses; i++) {
      busRoutes.add(new ArrayList<>());
    }
    this.totalCost = 0;
    this.totalDistance = 0;
  }

  public void addJobToBus(int busIndex, CleaningJob job) {
    busRoutes.get(busIndex).add(job);
  }

  public void removeJobFromBus(int busIndex, CleaningJob job) {
    busRoutes.get(busIndex).remove(job);
  }

  public void optimizeBusRoute(int busIndex, Bus bus) {
    List<CleaningJob> jobs = busRoutes.get(busIndex);
    if (jobs.isEmpty()) return;

    // Simple 2-opt optimization for TSP
    jobs.sort(Comparator.comparingInt(j -> j.timeWindow.start));

    boolean improved = true;
    while (improved) {
      improved = false;
      for (int i = 0; i < jobs.size() - 1; i++) {
        for (int j = i + 2; j < jobs.size(); j++) {
          if (improve2Opt(jobs, i, j)) {
            improved = true;
          }
        }
      }
    }

    calculateRouteCost(busIndex, bus);
  }

  private boolean improve2Opt(List<CleaningJob> jobs, int i, int j) {
    double currentDistance = calculateRouteDistance(jobs);

    // Reverse segment between i+1 and j
    Collections.reverse(jobs.subList(i + 1, j + 1));

    double newDistance = calculateRouteDistance(jobs);

    if (newDistance < currentDistance) {
      return true;
    } else {
      // Revert change
      Collections.reverse(jobs.subList(i + 1, j + 1));
      return false;
    }
  }

  private double calculateRouteDistance(List<CleaningJob> jobs) {
    if (jobs.isEmpty()) return 0;

    double distance = 0;
    Location prev = new Location(0, 0); // Depot

    for (CleaningJob job : jobs) {
      distance += prev.distanceTo(job.location);
      prev = job.location;
    }

    distance += prev.distanceTo(new Location(0, 0)); // Return to depot
    return distance;
  }

  private void calculateRouteCost(int busIndex, Bus bus) {
    List<CleaningJob> jobs = busRoutes.get(busIndex);
    double distance = calculateRouteDistance(jobs);
    double cost = distance * bus.fuelCostPerKm;

    // Add time window penalties
    int currentTime = 0;
    Location currentLocation = bus.currentLocation;

    for (CleaningJob job : jobs) {
      int travelTime = (int)(currentLocation.distanceTo(job.location) / 30.0 * 60); // 30 km/h
      currentTime += travelTime;

      if (currentTime > job.timeWindow.end) {
        cost += (currentTime - job.timeWindow.end) * job.penaltyPerMinuteLate;
      }

      currentTime += job.estimatedDurationMinutes;
      currentLocation = job.location;
    }
  }

  public double getTotalCost() {
    return totalCost;
  }

  public double getTotalDistance() {
    return totalDistance;
  }

  public List<List<CleaningJob>> getRoutes() {
    return new ArrayList<>(busRoutes);
  }

  public Solution clone() {
    Solution clone = new Solution(busRoutes.size());
    for (int i = 0; i < busRoutes.size(); i++) {
      clone.busRoutes.set(i, new ArrayList<>(busRoutes.get(i)));
    }
    clone.totalCost = this.totalCost;
    clone.totalDistance = this.totalDistance;
    return clone;
  }
}

// ALNS Operators
interface DestroyOperator {
  List<CleaningJob> destroy(Solution solution, Random random);
}

interface RepairOperator {
  void repair(Solution solution, List<CleaningJob> jobs, Random random);
}

class RandomDestroy implements DestroyOperator {
  @Override
  public List<CleaningJob> destroy(Solution solution, Random random) {
    List<CleaningJob> destroyed = new ArrayList<>();
    List<List<CleaningJob>> routes = solution.getRoutes();

    int jobsToDestroy = Math.min(10, routes.stream().mapToInt(List::size).sum() / 4);

    for (int i = 0; i < jobsToDestroy; i++) {
      int busIndex = random.nextInt(routes.size());
      if (!routes.get(busIndex).isEmpty()) {
        int jobIndex = random.nextInt(routes.get(busIndex).size());
        CleaningJob job = routes.get(busIndex).remove(jobIndex);
        destroyed.add(job);
      }
    }

    return destroyed;
  }
}

class WorstCostDestroy implements DestroyOperator {
  @Override
  public List<CleaningJob> destroy(Solution solution, Random random) {
    // Implementation for destroying highest cost jobs
    return new RandomDestroy().destroy(solution, random); // Simplified
  }
}

class TimeWindowDestroy implements DestroyOperator {
  @Override
  public List<CleaningJob> destroy(Solution solution, Random random) {
    // Implementation for destroying jobs with tight time windows
    return new RandomDestroy().destroy(solution, random); // Simplified
  }
}

class GeographicalDestroy implements DestroyOperator {
  @Override
  public List<CleaningJob> destroy(Solution solution, Random random) {
    // Implementation for destroying geographically close jobs
    return new RandomDestroy().destroy(solution, random); // Simplified
  }
}

class GreedyRepair implements RepairOperator {
  @Override
  public void repair(Solution solution, List<CleaningJob> jobs, Random random) {
    for (CleaningJob job : jobs) {
      int bestBus = findBestBusForJob(solution, job);
      solution.addJobToBus(bestBus, job);
    }
  }

  private int findBestBusForJob(Solution solution, CleaningJob job) {
    // Find bus with minimum cost increase
    return 0; // Simplified
  }
}

class BestPositionRepair implements RepairOperator {
  @Override
  public void repair(Solution solution, List<CleaningJob> jobs, Random random) {
    new GreedyRepair().repair(solution, jobs, random); // Simplified
  }
}

class RegretRepair implements RepairOperator {
  @Override
  public void repair(Solution solution, List<CleaningJob> jobs, Random random) {
    new GreedyRepair().repair(solution, jobs, random); // Simplified
  }
}

class RouteResult {
  public double totalCost;
  public double totalDistance;
  public List<List<CleaningJob>> routes;
}

/**
 * Main hybrid optimization system
 */
class HybridCleaningOptimizer {
  private final GeographicalClusterer clusterer;
  private final MILPAssignmentOptimizer assignmentOptimizer;
  private final ALNSRouteOptimizer routeOptimizer;
  private final ExecutorService executorService;

  public HybridCleaningOptimizer(int maxJobsPerCluster, double maxClusterRadius,
                                 int alnsIterations, double coolingRate, int threadPoolSize) {
    this.clusterer = new GeographicalClusterer(maxJobsPerCluster, maxClusterRadius);
    this.assignmentOptimizer = new MILPAssignmentOptimizer();
    this.routeOptimizer = new ALNSRouteOptimizer(alnsIterations, coolingRate);
    this.executorService = Executors.newFixedThreadPool(threadPoolSize);
  }

  public OptimizationResult optimize(List<CleaningJob> jobs, List<Cleaner> cleaners, List<Bus> buses) {
    System.out.println("=== HYBRID OPTIMIZATION STARTED ===");
    System.out.println("Jobs: " + jobs.size() + ", Cleaners: " + cleaners.size() + ", Buses: " + buses.size());

    long startTime = System.currentTimeMillis();

    // Phase 1: Geographical Clustering for decomposition
    System.out.println("\nPhase 1: Geographical Clustering...");
    List<JobCluster> clusters = clusterer.clusterJobs(jobs);
    System.out.println("Created " + clusters.size() + " clusters");

    // Phase 2: Parallel Assignment Optimization per cluster
    System.out.println("\nPhase 2: Parallel Assignment Optimization...");
    List<Future<AssignmentResult>> assignmentFutures = new ArrayList<>();

    for (JobCluster cluster : clusters) {
      Future<AssignmentResult> future = executorService.submit(() -> {
        List<CleaningJob> clusterJobs = new ArrayList<>(cluster.jobs);
        return assignmentOptimizer.optimizeAssignment(clusterJobs, cleaners);
      });
      assignmentFutures.add(future);
    }

    // Collect assignment results
    List<AssignmentResult> assignmentResults = new ArrayList<>();
    double totalAssignmentCost = 0;
    int totalUnassigned = 0;

    try {
      for (Future<AssignmentResult> future : assignmentFutures) {
        AssignmentResult result = future.get();
        assignmentResults.add(result);
        totalAssignmentCost += result.totalCost;
        totalUnassigned += result.unassignedJobs.size();
      }
    } catch (Exception e) {
      throw new RuntimeException("Assignment optimization failed", e);
    }

    System.out.println("Assignment completed. Cost: $" + String.format("%.2f", totalAssignmentCost) +
      ", Unassigned: " + totalUnassigned);

    // Phase 3: Route Optimization using ALNS
    System.out.println("\nPhase 3: Route Optimization with ALNS...");
    List<CleaningJob> assignedJobs = jobs.stream()
      .filter(job -> job.assignedCleaner != null)
      .collect(Collectors.toList());

    RouteResult routeResult = routeOptimizer.optimizeRoutes(assignedJobs, buses);

    // Phase 4: Post-optimization improvements
    System.out.println("\nPhase 4: Post-optimization improvements...");
    routeResult = applyPostOptimizations(routeResult, buses);

    long endTime = System.currentTimeMillis();
    double executionTime = (endTime - startTime) / 1000.0;

    // Create final result
    OptimizationResult finalResult = new OptimizationResult();
    finalResult.routes = routeResult.routes;
    finalResult.totalCost = totalAssignmentCost + routeResult.totalCost;
    finalResult.totalDistance = routeResult.totalDistance;
    finalResult.executionTimeSeconds = executionTime;
    finalResult.clustersCreated = clusters.size();
    finalResult.jobsAssigned = assignedJobs.size();
    finalResult.jobsUnassigned = totalUnassigned;

    System.out.println("\n=== OPTIMIZATION COMPLETED ===");
    System.out.println("Execution time: " + String.format("%.2f", executionTime) + " seconds");
    System.out.println("Total cost: $" + String.format("%.2f", finalResult.totalCost));
    System.out.println("Total distance: " + String.format("%.2f", finalResult.totalDistance) + " km");
    System.out.println("Jobs assigned: " + finalResult.jobsAssigned + "/" + jobs.size());

    return finalResult;
  }

  private RouteResult applyPostOptimizations(RouteResult routeResult, List<Bus> buses) {
    // Apply inter-route optimizations (Or-opt, cross-exchange)
    RouteResult optimized = routeResult;

    // Cross-exchange between routes
    boolean improved = true;
    int iterations = 0;

    while (improved && iterations < 50) {
      improved = false;
      iterations++;

      for (int i = 0; i < optimized.routes.size() - 1; i++) {
        for (int j = i + 1; j < optimized.routes.size(); j++) {
          if (attemptCrossExchange(optimized.routes.get(i), optimized.routes.get(j), buses.get(i), buses.get(j))) {
            improved = true;
          }
        }
      }
    }

    return optimized;
  }

  private boolean attemptCrossExchange(List<CleaningJob> route1, List<CleaningJob> route2, Bus bus1, Bus bus2) {
    if (route1.isEmpty() || route2.isEmpty()) return false;

    // Try swapping random segments
    Random random = new Random();

    if (route1.size() > 1 && route2.size() > 1) {
      int idx1 = random.nextInt(route1.size());
      int idx2 = random.nextInt(route2.size());

      CleaningJob job1 = route1.get(idx1);
      CleaningJob job2 = route2.get(idx2);

      // Calculate current cost
      double currentCost = calculateRouteCost(route1, bus1) + calculateRouteCost(route2, bus2);

      // Perform swap
      route1.set(idx1, job2);
      route2.set(idx2, job1);

      // Calculate new cost
      double newCost = calculateRouteCost(route1, bus1) + calculateRouteCost(route2, bus2);

      if (newCost < currentCost) {
        return true;
      } else {
        // Revert swap
        route1.set(idx1, job1);
        route2.set(idx2, job2);
        return false;
      }
    }

    return false;
  }

  private double calculateRouteCost(List<CleaningJob> route, Bus bus) {
    if (route.isEmpty()) return 0;

    double distance = 0;
    double cost = 0;
    Location prev = bus.currentLocation;

    for (CleaningJob job : route) {
      double segmentDistance = prev.distanceTo(job.location);
      distance += segmentDistance;
      prev = job.location;
    }

    // Return to depot
    distance += prev.distanceTo(bus.currentLocation);
    cost = distance * bus.fuelCostPerKm;

    return cost;
  }

  public void shutdown() {
    executorService.shutdown();
    try {
      if (!executorService.awaitTermination(60, TimeUnit.SECONDS)) {
        executorService.shutdownNow();
      }
    } catch (InterruptedException e) {
      executorService.shutdownNow();
    }
  }
}

class OptimizationResult {
  public List<List<CleaningJob>> routes;
  public double totalCost;
  public double totalDistance;
  public double executionTimeSeconds;
  public int clustersCreated;
  public int jobsAssigned;
  public int jobsUnassigned;

  public void printDetailedResults() {
    System.out.println("\n=== DETAILED OPTIMIZATION RESULTS ===");
    System.out.println("╔══════════════════════════════════════╗");
    System.out.println("║            SUMMARY METRICS           ║");
    System.out.println("╠══════════════════════════════════════╣");
    System.out.println("║ Total Cost:        $" + String.format("%10.2f", totalCost) + " ║");
    System.out.println("║ Total Distance:    " + String.format("%10.2f", totalDistance) + " km ║");
    System.out.println("║ Execution Time:    " + String.format("%10.2f", executionTimeSeconds) + " s  ║");
    System.out.println("║ Clusters Created:  " + String.format("%10d", clustersCreated) + "    ║");
    System.out.println("║ Jobs Assigned:     " + String.format("%10d", jobsAssigned) + "    ║");
    System.out.println("║ Jobs Unassigned:   " + String.format("%10d", jobsUnassigned) + "    ║");
    System.out.println("║ Success Rate:      " + String.format("%10.1f", (double)jobsAssigned/(jobsAssigned+jobsUnassigned)*100) + "% ║");
    System.out.println("╚══════════════════════════════════════╝");

    System.out.println("\n=== ROUTE DETAILS ===");
    for (int i = 0; i < routes.size(); i++) {
      List<CleaningJob> route = routes.get(i);
      if (!route.isEmpty()) {
        System.out.println("\nRoute " + (i + 1) + " (Bus " + (i + 1) + "):");
        System.out.println("  Jobs: " + route.size());

        double routeDistance = 0;
        Location prev = new Location(0, 0);

        for (int j = 0; j < route.size(); j++) {
          CleaningJob job = route.get(j);
          double segmentDistance = prev.distanceTo(job.location);
          routeDistance += segmentDistance;

          System.out.println("    " + (j + 1) + ". Job #" + job.id +
            " (" + job.cleaningType + ") " +
            " - Location: (" + String.format("%.1f", job.location.x) +
            ", " + String.format("%.1f", job.location.y) + ")" +
            " - Duration: " + job.estimatedDurationMinutes + "min" +
            " - Window: " + job.timeWindow.start + "-" + job.timeWindow.end +
            " - Cleaner: " + (job.assignedCleaner != null ? job.assignedCleaner.name : "None"));

          prev = job.location;
        }

        routeDistance += prev.distanceTo(new Location(0, 0)); // Return to depot
        System.out.println("  Total Route Distance: " + String.format("%.2f", routeDistance) + " km");
      }
    }
  }
}

/**
 * Performance monitoring and metrics
 */
class PerformanceMonitor {
  private final Map<String, Long> timings = new HashMap<>();
  private final Map<String, Double> metrics = new HashMap<>();

  public void startTimer(String operation) {
    timings.put(operation + "_start", System.currentTimeMillis());
  }

  public void endTimer(String operation) {
    long start = timings.getOrDefault(operation + "_start", System.currentTimeMillis());
    long duration = System.currentTimeMillis() - start;
    timings.put(operation + "_duration", duration);
    metrics.put(operation + "_seconds", duration / 1000.0);
  }

  public void recordMetric(String name, double value) {
    metrics.put(name, value);
  }

  public void printReport() {
    System.out.println("\n=== PERFORMANCE REPORT ===");
    metrics.entrySet().stream()
      .sorted(Map.Entry.comparingByKey())
      .forEach(entry -> System.out.println(entry.getKey() + ": " +
        String.format("%.3f", entry.getValue())));
  }
}

/**
 * Configuration class for system parameters
 */
class OptimizationConfig {
  // Clustering parameters
  public int maxJobsPerCluster = 50;
  public double maxClusterRadius = 20.0; // km

  // ALNS parameters
  public int alnsIterations = 1000;
  public double alnsCoolingRate = 0.995;

  // Performance parameters
  public int threadPoolSize = Runtime.getRuntime().availableProcessors();
  public int maxPostOptIterations = 100;

  // Problem-specific parameters
  public double averageSpeedKmh = 30.0;
  public double timeWindowPenaltyMultiplier = 2.0;
  public boolean useParallelProcessing = true;

  public static OptimizationConfig getDefaultConfig() {
    return new OptimizationConfig();
  }

  public static OptimizationConfig getLargeScaleConfig() {
    OptimizationConfig config = new OptimizationConfig();
    config.maxJobsPerCluster = 100;
    config.alnsIterations = 2000;
    config.threadPoolSize = Math.max(8, Runtime.getRuntime().availableProcessors());
    return config;
  }
}

/**
 * Large-scale demonstration and testing
 */
class LargeScaleCleaningDemo {
  private static final Random RANDOM = new Random(42);

  public static void main(String[] args) {
    System.out.println("=== LARGE-SCALE CLEANING SERVICE OPTIMIZATION ===\n");

    // Test different scales
    runScalabilityTest(100, 20, 5);   // Medium scale
    runScalabilityTest(500, 50, 15);  // Large scale
    runScalabilityTest(1000, 100, 25); // Very large scale
  }

  private static void runScalabilityTest(int numJobs, int numCleaners, int numBuses) {
    System.out.println("\n" + "=".repeat(60));
    System.out.println("TESTING SCALE: " + numJobs + " jobs, " + numCleaners + " cleaners, " + numBuses + " buses");
    System.out.println("=".repeat(60));

    // Generate test data
    List<CleaningJob> jobs = generateLargeScaleJobs(numJobs);
    List<Cleaner> cleaners = generateLargeScaleCleaners(numCleaners);
    List<Bus> buses = generateLargeScaleBuses(numBuses);

    // Configure optimizer for scale
    OptimizationConfig config = numJobs > 500 ?
      OptimizationConfig.getLargeScaleConfig() :
      OptimizationConfig.getDefaultConfig();

    // Create and run optimizer
    HybridCleaningOptimizer optimizer = new HybridCleaningOptimizer(
      config.maxJobsPerCluster,
      config.maxClusterRadius,
      config.alnsIterations,
      config.alnsCoolingRate,
      config.threadPoolSize
    );

    // Monitor performance
    PerformanceMonitor monitor = new PerformanceMonitor();
    monitor.startTimer("total_optimization");

    // Run optimization
    OptimizationResult result = optimizer.optimize(jobs, cleaners, buses);

    monitor.endTimer("total_optimization");
    monitor.recordMetric("jobs_per_second", numJobs / result.executionTimeSeconds);
    monitor.recordMetric("cost_per_job", result.totalCost / numJobs);
    monitor.recordMetric("distance_per_job", result.totalDistance / numJobs);

    // Print results
    result.printDetailedResults();
    monitor.printReport();


    // Calculate efficiency metrics
    double efficiency = (double) result.jobsAssigned / (result.jobsAssigned + result.jobsUnassigned);
    double avgJobsPerRoute = result.routes.stream()
      .mapToInt(List::size)
      .filter(size -> size > 0)
      .average()
      .orElse(0);

    System.out.println("\n=== EFFICIENCY METRICS ===");
    System.out.println("Assignment Efficiency: " + String.format("%.1f%%", efficiency * 100));
    System.out.println("Average Jobs per Route: " + String.format("%.1f", avgJobsPerRoute));
    System.out.println("Cost per Job: $" + String.format("%.2f", result.totalCost / numJobs));
    System.out.println("Processing Speed: " + String.format("%.1f", numJobs / result.executionTimeSeconds) + " jobs/second");

    // Cleanup
    optimizer.shutdown();
  }

  private static List<CleaningJob> generateLargeScaleJobs(int count) {
    List<CleaningJob> jobs = new ArrayList<>();
    CleaningType[] types = CleaningType.values();

    // Create realistic geographical distribution
    double cityRadius = Math.sqrt(count) * 0.5; // Scale city size with job count

    for (int i = 0; i < count; i++) {
      // Generate clustered locations (realistic city distribution)
      Location location = generateClusteredLocation(cityRadius);

      CleaningType type = types[RANDOM.nextInt(types.length)];
      int duration = 30 + RANDOM.nextInt(180); // 30-210 minutes

      // Generate realistic time windows
      int startTime = 360 + RANDOM.nextInt(600); // 6 AM to 4 PM start
      int windowSize = 120 + RANDOM.nextInt(240); // 2-6 hour windows
      TimeWindow timeWindow = new TimeWindow(startTime, startTime + windowSize);

      int priority = 1 + RANDOM.nextInt(5);
      double penalty = 0.5 + RANDOM.nextDouble() * 2.0; // $0.5-2.5 per minute late

      jobs.add(new CleaningJob(i + 1, location, type, duration, timeWindow, priority, penalty));
    }

    return jobs;
  }

  private static Location generateClusteredLocation(double cityRadius) {
    // Generate locations with realistic clustering (multiple business districts)
    int numClusters = Math.max(3, (int)(cityRadius / 10));

    // Select random cluster center
    double clusterCenterX = (RANDOM.nextDouble() - 0.5) * cityRadius * 1.5;
    double clusterCenterY = (RANDOM.nextDouble() - 0.5) * cityRadius * 1.5;

    // Add noise around cluster center
    double noiseRadius = cityRadius * 0.2;
    double angle = RANDOM.nextDouble() * 2 * Math.PI;
    double radius = RANDOM.nextGaussian() * noiseRadius * 0.3;

    double x = clusterCenterX + Math.cos(angle) * radius;
    double y = clusterCenterY + Math.sin(angle) * radius;

    return new Location(x, y);
  }

  private static List<Cleaner> generateLargeScaleCleaners(int count) {
    List<Cleaner> cleaners = new ArrayList<>();
    CleaningType[] types = CleaningType.values();

    for (int i = 0; i < count; i++) {
      // Generate realistic skill combinations
      Set<CleaningType> skills = new HashSet<>();
      int numSkills = 1 + RANDOM.nextInt(4); // 1-4 skills per cleaner

      for (int j = 0; j < numSkills; j++) {
        skills.add(types[RANDOM.nextInt(types.length)]);
      }

      int workingMinutes = 360 + RANDOM.nextInt(240); // 6-10 hours
      double hourlyRate = 12.0 + RANDOM.nextDouble() * 8.0; // $12-20/hour

      cleaners.add(new Cleaner(i + 1, "Cleaner_" + (i + 1), skills, workingMinutes, hourlyRate));
    }

    return cleaners;
  }

  private static List<Bus> generateLargeScaleBuses(int count) {
    List<Bus> buses = new ArrayList<>();

    for (int i = 0; i < count; i++) {
      int capacity = 3 + RANDOM.nextInt(8); // 3-10 passengers
      double fuelCost = 0.3 + RANDOM.nextDouble() * 0.4; // $0.3-0.7 per km
      int maxWorkingMinutes = 480 + RANDOM.nextInt(120); // 8-10 hours

      buses.add(new Bus(i + 1, capacity, fuelCost, maxWorkingMinutes));
    }

    return buses;
  }
}