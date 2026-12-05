package ing.prometheusreengineer.minecraft.loader.core;

import java.util.ArrayList;
import java.util.List;

/**
 * One entry of patches.json, read with Gson.
 */
public class Patch {
    /**
     * A display name. Logs name the patch by {@link #project()} instead.
     */
    public String name;
    /**
     * Classes that only exist when the patch's target is installed. Any one of them is enough: a target usually has a
     * different entry class on each platform (Essential has one for Fabric, LaunchWrapper and ModLauncher).
     */
    public List<String> classPaths;
    /**
     * The single class of the format before {@link #classPaths}, which main's patches.json and older caches still use
     * until stage 0 is released. Read too, so this core still finds those patches.
     */
    public String classPath;
    /**
     * The GitHub repo (under prometheusreengineering) whose latest release has the patch jar.
     */
    public String repositoryName;
    /**
     * Optional: the patch's folder, log and settings name ({@code PatchContext.project}). Defaults to
     * {@link #repositoryName} without its {@code minecraft-} prefix, ex: {@code essential}.
     */
    public String project;
    /**
     * Optional: the oldest core the patch works with, ex: {@code 2.1.0}, because it uses lib API that older cores
     * (which carry an older lib) don't have. An older core skips the patch.
     */
    public String minCore;

    public Patch(String name, List<String> classPaths, String repositoryName) {
        this.name = name;
        this.classPaths = classPaths;
        this.repositoryName = repositoryName;
    }

    /**
     * {@link #classPaths} and {@link #classPath} together.
     */
    List<String> classes() {
        List<String> classes = new ArrayList<>();
        if (classPaths != null) classes.addAll(classPaths);
        if (classPath != null) classes.add(classPath);
        return classes;
    }

    String project() {
        if (project != null && !project.isEmpty()) return project;
        return repositoryName.startsWith("minecraft-") ? repositoryName.substring("minecraft-".length()) : repositoryName;
    }
}
