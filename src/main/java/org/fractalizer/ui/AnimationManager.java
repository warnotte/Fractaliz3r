package org.fractalizer.ui;

import org.fractalizer.animation.AnimationTrack;
import org.fractalizer.animation.Easing;
import org.fractalizer.animation.Timeline;
import org.fractalizer.config.FractalConfig;
import org.fractalizer.engine.Camera;
import org.fractalizer.fractals.AbstractFractalParams;
import org.fractalizer.fractals.AnimatableParameter;
import org.fractalizer.fractals.FractalType;
import org.fractalizer.fractals.NodeGraphParams;
import org.fractalizer.graph.NodeGraphAnimationHelper;
import org.fractalizer.graph.NodeGraphAnimationHelper.NodeAnimInfo;
import org.fractalizer.ui.timeline.TimelineWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javafx.scene.paint.Color;

/**
 * Manages animation timeline and keyframe operations.
 * Supports both global tracks (camera, FOV, lighting) and
 * fractal-specific tracks discovered via @Animatable annotations.
 */
public class AnimationManager {

    private final Timeline timeline;
    private final TimelineWidget timelineWidget;
    private final Supplier<AbstractFractalParams> paramsSupplier;
    private final Runnable onRenderRequest;
    private final Consumer<String> statusUpdater;

    // Callback fired after timeline values are applied to params (for UI refresh)
    private Runnable onParamsApplied;

    // Current fractal type and its animatable descriptors
    private FractalType currentFractalType;
    private List<AnimatableParameter> currentFractalDescriptors = List.of();

    // Node graph animation state
    private NodeGraphParams currentNodeGraphParams;
    private List<NodeAnimInfo> currentNodeAnimInfos = List.of();

    // Playback state
    private long lastPlaybackTime = 0;

    public AnimationManager(Supplier<AbstractFractalParams> paramsSupplier,
                            Runnable onRenderRequest,
                            Runnable onPositionUpdate,
                            Consumer<String> statusUpdater) {
        this.paramsSupplier = paramsSupplier;
        this.onRenderRequest = onRenderRequest;
        this.statusUpdater = statusUpdater;

        // Create timeline with default settings
        this.timeline = new Timeline(10.0, 30.0);
        initializeTimelineTracks();

        // Create timeline widget
        this.timelineWidget = new TimelineWidget(timeline);
        timelineWidget.setOnRenderRequest(onRenderRequest);
        timelineWidget.setOnTimeChange(time -> {
            applyTimelineToParams();
            if (onPositionUpdate != null) {
                onPositionUpdate.run();
            }
        });
        timelineWidget.setOnKeyframeAdded(this::addKeyframeAtCurrentTime);
        timelineWidget.setOnKeyframeUpdated(this::updateSelectedKeyframe);
    }

    /** The tracks that follow a curve through their keyframes unless a file says otherwise: the camera's. */
    private static final java.util.Set<String> SPLINE_BY_DEFAULT = java.util.Set.of("camPos", "camQuat");

    private void initializeTimelineTracks() {
        // Camera tracks
        // In double: a dive ends closer to its surface than a float position can tell apart.
        timeline.createTrack("camPos", double[].class, new double[]{0, 0, -3});
        timeline.setTrackSplineInterpolation("camPos", true);
        timeline.createTrack("camQuat", float[].class, new float[]{0, 0, 0, 1});
        timeline.setTrackSplineInterpolation("camQuat", true);

        // Common params
        timeline.createTrack("fov", Float.class, 60.0f);

        // Depth of Field
        timeline.createTrack("focalDistance", Float.class, 2.5f);
        timeline.createTrack("aperture", Float.class, 0.02f);

        // Light direction
        timeline.createTrack("lightDir", float[].class, new float[]{1.0f, 1.0f, 0.5f});
        timeline.createTrack("extraLightIntensity", Float.class, 1.5f);
        timeline.createTrack("extraLightAreaRadius", Float.class, 0.03f);

        // The sun and the air: an atmosphere that changes through a film (a day passing, the air thickening)
        timeline.createTrack("lightColor", float[].class, new float[]{1.0f, 1.0f, 1.0f});
        timeline.createTrack("lightIntensity", Float.class, 1.0f);
        timeline.createTrack("fogDensity", Float.class, 0.15f);
        timeline.createTrack("fogColor", float[].class, new float[]{0.5f, 0.6f, 0.7f});
        timeline.createTrack("fogScattering", Float.class, 0.5f);

        // Base hue
        timeline.createTrack("baseHue", float[].class, new float[]{0.6f, 0.3f, 0.1f});

        // Erosion
        timeline.createTrack("erosionTime", Float.class, 0.0f);
        timeline.createTrack("erosionStrength", Float.class, 0.5f);
        timeline.createTrack("erosionScale", Float.class, 1.0f);

        // Crystallization
        timeline.createTrack("crystalTime", Float.class, 0.0f);
        timeline.createTrack("crystalStrength", Float.class, 0.5f);
        timeline.createTrack("crystalScale", Float.class, 1.0f);

        // Moss
        timeline.createTrack("mossTime", Float.class, 0.0f);
        timeline.createTrack("mossStrength", Float.class, 0.5f);
        timeline.createTrack("mossScale", Float.class, 1.0f);

        // Ocean
        timeline.createTrack("oceanTime", Float.class, 0.0f);
        timeline.createTrack("skyTime", Float.class, 0.0f);

        // Boolean/Morph
        timeline.createTrack("boolBlend", Float.class, 0.0f);
    }

    // ========================================================================
    // Fractal-specific track management
    // ========================================================================

    /**
     * Called when the fractal type changes. Discovers animatable parameters
     * via reflection and creates/updates timeline tracks and widget display.
     */
    public void onFractalTypeChanged(FractalType type, AbstractFractalParams params) {
        this.currentFractalType = type;
        this.currentNodeGraphParams = null;
        this.currentNodeAnimInfos = List.of();
        this.currentFractalDescriptors = params.getAnimatableParameters();

        String kernelName = params.getKernelName();

        // Ensure timeline tracks exist for each animatable parameter
        for (AnimatableParameter desc : currentFractalDescriptors) {
            String trackName = desc.trackName(kernelName);
            if (timeline.getTrack(trackName) == null) {
                // Create track with default value from current params
                Object currentValue = desc.getter().get();
                if (desc.valueType() == Float.class) {
                    timeline.createTrack(trackName, Float.class, ((Number) currentValue).floatValue());
                } else if (desc.valueType() == Integer.class) {
                    timeline.createTrack(trackName, Integer.class, ((Number) currentValue).intValue());
                } else if (desc.valueType() == Double.class) {
                    timeline.createTrack(trackName, Double.class, ((Number) currentValue).doubleValue());
                }
            }
        }

        // Build TrackInfo list for the widget with auto-generated colors
        List<TimelineWidget.TrackInfo> fractalTrackInfos = new ArrayList<>();
        for (int i = 0; i < currentFractalDescriptors.size(); i++) {
            AnimatableParameter desc = currentFractalDescriptors.get(i);
            String trackName = desc.trackName(kernelName);
            // Generate color by hue rotation
            double hue = (i * 37.0) % 360; // golden angle-ish spread
            Color color = Color.hsb(hue, 0.6, 0.9);
            fractalTrackInfos.add(new TimelineWidget.TrackInfo(trackName, desc.displayName(), color));
        }

        timelineWidget.updateFractalTracks(type.getDisplayName(), fractalTrackInfos);
    }

    /**
     * Called when the node graph changes (structure or type switch to NODE_GRAPH).
     * Discovers animatable parameters from all nodes and updates timeline tracks.
     */
    public void onNodeGraphChanged(NodeGraphParams ngp) {
        this.currentNodeGraphParams = ngp;
        this.currentFractalType = FractalType.NODE_GRAPH;
        this.currentFractalDescriptors = List.of();

        if (ngp == null || ngp.getGraphRoot() == null) {
            currentNodeAnimInfos = List.of();
            timelineWidget.updateNodeGraphTracks(List.of());
            return;
        }

        currentNodeAnimInfos = NodeGraphAnimationHelper.discoverAnimatableParameters(ngp.getGraphRoot());

        // Ensure timeline tracks exist for each discovered parameter
        for (NodeAnimInfo info : currentNodeAnimInfos) {
            for (AnimatableParameter param : info.parameters()) {
                String trackName = info.nodeName() + "." + param.name();
                if (timeline.getTrack(trackName) == null) {
                    Object currentValue = param.getter().get();
                    if (param.valueType() == Float.class) {
                        timeline.createTrack(trackName, Float.class, ((Number) currentValue).floatValue());
                    } else if (param.valueType() == Integer.class) {
                        timeline.createTrack(trackName, Integer.class, ((Number) currentValue).intValue());
                    } else if (param.valueType() == Double.class) {
                        timeline.createTrack(trackName, Double.class, ((Number) currentValue).doubleValue());
                    }
                }
            }
        }

        // Build TrackInfo list with group headers per node
        List<TimelineWidget.TrackInfo> trackInfos = new ArrayList<>();
        for (NodeAnimInfo info : currentNodeAnimInfos) {
            trackInfos.add(TimelineWidget.TrackInfo.groupHeader(info.nodeName(), info.groupColor()));
            for (int i = 0; i < info.parameters().size(); i++) {
                AnimatableParameter param = info.parameters().get(i);
                String trackName = info.nodeName() + "." + param.name();
                double hue = (i * 37.0) % 360;
                Color color = Color.hsb(hue, 0.6, 0.9).interpolate(info.groupColor(), 0.3);
                trackInfos.add(new TimelineWidget.TrackInfo(trackName, param.displayName(), color));
            }
        }

        timelineWidget.updateNodeGraphTracks(trackInfos);
    }

    /**
     * Rename animation tracks when a node is renamed in the graph.
     * Copies keyframes from old track names to new ones.
     */
    @SuppressWarnings("unchecked")
    public void renameNodeTracks(String oldName, String newName) {
        String oldPrefix = oldName + ".";
        String newPrefix = newName + ".";

        List<AnimationTrack<?>> tracksToRename = new ArrayList<>();
        for (AnimationTrack<?> track : timeline.getTracks()) {
            if (track.getName().startsWith(oldPrefix)) {
                tracksToRename.add(track);
            }
        }

        for (AnimationTrack<?> oldTrack : tracksToRename) {
            String suffix = oldTrack.getName().substring(oldPrefix.length());
            String newTrackName = newPrefix + suffix;

            // Create new track with same type and default
            AnimationTrack<?> newTrack = timeline.getTrack(newTrackName);
            if (newTrack == null) {
                newTrack = timeline.createTrack(newTrackName, (Class) oldTrack.getValueType(), oldTrack.getDefaultValue());
            }
            newTrack.setSplineInterpolation(oldTrack.isSplineInterpolation());

            // Copy keyframes
            for (var kf : oldTrack.getKeyframes()) {
                ((AnimationTrack<Object>) newTrack).setKeyframe(kf.getTime(), kf.getValue(), kf.getEasing());
            }

            // Remove old track
            timeline.removeTrack(oldTrack.getName());
        }
    }

    // ========================================================================
    // Keyframe operations
    // ========================================================================

    /**
     * Add a keyframe at the current time.
     * If tracks are selected (via label clicks), only add for those tracks.
     * Otherwise, add for all tracks.
     */
    public void addKeyframeAtCurrentTime() {
        java.util.Set<String> selected = timelineWidget.getSelectedTrackNames();
        if (!selected.isEmpty()) {
            addKeyframeForSelectedTracks(selected);
        } else if (timelineWidget.getSelectedTrackName() != null) {
            // Single keyframe diamond selected — update just that track
            addKeyframeForSelectedTracks(java.util.Set.of(timelineWidget.getSelectedTrackName()));
        } else {
            addKeyframeForAllTracks();
        }
    }

    /**
     * Add keyframes for all tracks at the current time.
     */
    public void addKeyframeForAllTracks() {
        AbstractFractalParams params = paramsSupplier.get();
        if (params == null) return;

        double time = timeline.getCurrentTime();
        Easing easing = timelineWidget.getSelectedEasing();

        // Add keyframes for global tracks
        addKeyframeForTrack("camPos", time, easing, params);
        addKeyframeForTrack("camQuat", time, easing, params);
        addKeyframeForTrack("fov", time, easing, params);
        addKeyframeForTrack("focalDistance", time, easing, params);
        addKeyframeForTrack("aperture", time, easing, params);
        addKeyframeForTrack("lightDir", time, easing, params);
        addKeyframeForTrack("extraLightIntensity", time, easing, params);
        addKeyframeForTrack("extraLightAreaRadius", time, easing, params);
        addKeyframeForTrack("lightColor", time, easing, params);
        addKeyframeForTrack("lightIntensity", time, easing, params);
        addKeyframeForTrack("fogDensity", time, easing, params);
        addKeyframeForTrack("fogColor", time, easing, params);
        addKeyframeForTrack("fogScattering", time, easing, params);
        addKeyframeForTrack("baseHue", time, easing, params);
        addKeyframeForTrack("erosionTime", time, easing, params);
        addKeyframeForTrack("erosionStrength", time, easing, params);
        addKeyframeForTrack("erosionScale", time, easing, params);
        addKeyframeForTrack("crystalTime", time, easing, params);
        addKeyframeForTrack("crystalStrength", time, easing, params);
        addKeyframeForTrack("crystalScale", time, easing, params);
        addKeyframeForTrack("mossTime", time, easing, params);
        addKeyframeForTrack("mossStrength", time, easing, params);
        addKeyframeForTrack("mossScale", time, easing, params);
        addKeyframeForTrack("oceanTime", time, easing, params);
        addKeyframeForTrack("skyTime", time, easing, params);
        addKeyframeForTrack("boolBlend", time, easing, params);

        // Add keyframes for fractal-specific or node graph tracks
        if (currentNodeGraphParams != null) {
            addNodeGraphKeyframes(time, easing);
        } else {
            addFractalKeyframes(time, easing, params);
        }

        timelineWidget.refresh();
        if (statusUpdater != null) {
            statusUpdater.accept(String.format("Keyframes added at %.2fs", time));
        }
    }

    /**
     * Update only the selected tracks' keyframes at the current time.
     * If no tracks are selected, adds for all tracks.
     */
    public void updateSelectedKeyframe() {
        java.util.Set<String> selected = timelineWidget.getSelectedTrackNames();
        if (!selected.isEmpty()) {
            addKeyframeForSelectedTracks(selected);
        } else if (timelineWidget.getSelectedTrackName() != null) {
            addKeyframeForSelectedTracks(java.util.Set.of(timelineWidget.getSelectedTrackName()));
        } else {
            addKeyframeForAllTracks();
        }
    }

    /**
     * Add/update keyframes for the given set of tracks.
     */
    private void addKeyframeForSelectedTracks(java.util.Set<String> trackNames) {
        AbstractFractalParams params = paramsSupplier.get();
        if (params == null) return;

        double time = timeline.getCurrentTime();
        Easing easing = timelineWidget.getSelectedEasing();

        for (String trackName : trackNames) {
            addKeyframeForTrack(trackName, time, easing, params);
        }

        timelineWidget.refresh();
        if (statusUpdater != null) {
            if (trackNames.size() == 1) {
                statusUpdater.accept(String.format("Updated %s at %.2fs", trackNames.iterator().next(), time));
            } else {
                statusUpdater.accept(String.format("Updated %d tracks at %.2fs", trackNames.size(), time));
            }
        }
    }

    /**
     * Add a keyframe for a specific track (global or fractal-specific).
     */
    private void addKeyframeForTrack(String trackName, double time, Easing easing, AbstractFractalParams params) {
        Camera camera = params.getCamera();

        switch (trackName) {
            case "camPos" -> {
                timeline.setKeyframe("camPos", time, camera.getPositionD().clone(), easing);
            }
            case "camQuat" -> {
                float[] quat = camera.getQuaternion();
                timeline.setKeyframe("camQuat", time, new float[]{quat[0], quat[1], quat[2], quat[3]}, easing);
            }
            case "fov" -> timeline.setKeyframe("fov", time, (float) Math.toDegrees(params.getFov()), easing);
            case "focalDistance" -> timeline.setKeyframe("focalDistance", time, params.getFocalDistance(), easing);
            case "aperture" -> timeline.setKeyframe("aperture", time, params.getAperture(), easing);
            case "lightDir" -> timeline.setKeyframe("lightDir", time, new float[]{
                    params.getLightX(), params.getLightY(), params.getLightZ()
            }, easing);
            case "extraLightIntensity" -> timeline.setKeyframe("extraLightIntensity", time, params.getExtraLightIntensity(), easing);
            case "extraLightAreaRadius" -> timeline.setKeyframe("extraLightAreaRadius", time, params.getExtraLightAreaRadius(), easing);
            case "lightColor" -> timeline.setKeyframe("lightColor", time, new float[]{
                    params.getLightR(), params.getLightG(), params.getLightB()
            }, easing);
            case "lightIntensity" -> timeline.setKeyframe("lightIntensity", time, params.getLightIntensity(), easing);
            case "fogDensity" -> timeline.setKeyframe("fogDensity", time, params.getFogDensity(), easing);
            case "fogColor" -> timeline.setKeyframe("fogColor", time, params.getFogColor().clone(), easing);
            case "fogScattering" -> timeline.setKeyframe("fogScattering", time, params.getFogScattering(), easing);
            case "baseHue" -> timeline.setKeyframe("baseHue", time, new float[]{
                    params.getHueR(), params.getHueG(), params.getHueB()
            }, easing);
            case "erosionTime" -> timeline.setKeyframe("erosionTime", time, params.getErosionTime(), easing);
            case "erosionStrength" -> timeline.setKeyframe("erosionStrength", time, params.getErosionStrength(), easing);
            case "erosionScale" -> timeline.setKeyframe("erosionScale", time, params.getErosionScale(), easing);
            case "crystalTime" -> timeline.setKeyframe("crystalTime", time, params.getCrystalTime(), easing);
            case "crystalStrength" -> timeline.setKeyframe("crystalStrength", time, params.getCrystalStrength(), easing);
            case "crystalScale" -> timeline.setKeyframe("crystalScale", time, params.getCrystalScale(), easing);
            case "mossTime" -> timeline.setKeyframe("mossTime", time, params.getMossTime(), easing);
            case "mossStrength" -> timeline.setKeyframe("mossStrength", time, params.getMossStrength(), easing);
            case "mossScale" -> timeline.setKeyframe("mossScale", time, params.getMossScale(), easing);
            case "oceanTime" -> timeline.setKeyframe("oceanTime", time, params.getOceanTime(), easing);
            case "skyTime" -> timeline.setKeyframe("skyTime", time, params.getSkyTime(), easing);
            case "boolBlend" -> timeline.setKeyframe("boolBlend", time, params.getBoolBlend(), easing);
            default -> {
                // Check node graph tracks first, then fractal-specific
                if (currentNodeGraphParams != null) {
                    addNodeGraphKeyframeForTrack(trackName, time, easing);
                } else {
                    addFractalKeyframeForTrack(trackName, time, easing, params);
                }
            }
        }
    }

    /**
     * Add keyframes for all fractal-specific animatable parameters.
     */
    private void addFractalKeyframes(double time, Easing easing, AbstractFractalParams params) {
        if (currentFractalType == null) return;

        String kernelName = params.getKernelName();
        List<AnimatableParameter> descriptors = params.getAnimatableParameters();

        for (AnimatableParameter desc : descriptors) {
            String trackName = desc.trackName(kernelName);
            Object value = desc.getter().get();
            setFractalKeyframeValue(trackName, time, value, desc.valueType(), easing);
        }
    }

    /**
     * Add a keyframe for a single fractal-specific track by name.
     */
    private void addFractalKeyframeForTrack(String trackName, double time, Easing easing, AbstractFractalParams params) {
        String kernelName = params.getKernelName();
        List<AnimatableParameter> descriptors = params.getAnimatableParameters();

        for (AnimatableParameter desc : descriptors) {
            if (desc.trackName(kernelName).equals(trackName)) {
                Object value = desc.getter().get();
                setFractalKeyframeValue(trackName, time, value, desc.valueType(), easing);
                return;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void setFractalKeyframeValue(String trackName, double time, Object value, Class<?> valueType, Easing easing) {
        AnimationTrack<?> track = timeline.getTrack(trackName);
        if (track == null) return;

        if (valueType == Float.class) {
            ((AnimationTrack<Float>) track).setKeyframe(time, ((Number) value).floatValue(), easing);
        } else if (valueType == Integer.class) {
            ((AnimationTrack<Integer>) track).setKeyframe(time, ((Number) value).intValue(), easing);
        } else if (valueType == Double.class) {
            ((AnimationTrack<Double>) track).setKeyframe(time, ((Number) value).doubleValue(), easing);
        }
    }

    /**
     * Apply current timeline values to fractal parameters.
     */
    public void applyTimelineToParams() {
        AbstractFractalParams params = paramsSupplier.get();
        if (params == null) return;

        Camera camera = params.getCamera();

        // Apply camera position
        if (timeline.getTrack("camPos").hasKeyframes()) {
            double[] pos = timeline.getValue("camPos");
            camera.setPosition(pos[0], pos[1], pos[2]);
        }

        // Apply camera rotation
        if (timeline.getTrack("camQuat").hasKeyframes()) {
            float[] quat = timeline.getValue("camQuat");
            camera.setQuaternion(quat[0], quat[1], quat[2], quat[3]);
        }

        // Apply FOV
        if (timeline.getTrack("fov").hasKeyframes()) {
            float fovDegrees = timeline.getValue("fov");
            params.fov(fovDegrees);
        }

        // Apply DoF
        if (timeline.getTrack("focalDistance").hasKeyframes()) {
            params.setFocalDistance(timeline.getValue("focalDistance"));
        }
        if (timeline.getTrack("aperture").hasKeyframes()) {
            params.setAperture(timeline.getValue("aperture"));
        }

        // Apply light direction
        if (timeline.getTrack("lightDir").hasKeyframes()) {
            float[] lightDir = timeline.getValue("lightDir");
            params.lightDirection(lightDir[0], lightDir[1], lightDir[2]);
        }
        if (timeline.getTrack("extraLightIntensity").hasKeyframes()) {
            params.setExtraLightIntensity(timeline.getValue("extraLightIntensity"));
        }
        if (timeline.getTrack("extraLightAreaRadius").hasKeyframes()) {
            params.setExtraLightAreaRadius(timeline.getValue("extraLightAreaRadius"));
        }

        // Apply the sun's colour and strength, and the air
        if (timeline.getTrack("lightColor").hasKeyframes()) {
            float[] c = timeline.getValue("lightColor");
            params.setLightColor(Math.max(0f, c[0]), Math.max(0f, c[1]), Math.max(0f, c[2]));
        }
        if (timeline.getTrack("lightIntensity").hasKeyframes()) {
            params.setLightIntensity(Math.max(0f, timeline.<Float>getValue("lightIntensity")));
        }
        if (timeline.getTrack("fogDensity").hasKeyframes()) {
            params.setFogDensity(Math.max(0f, timeline.<Float>getValue("fogDensity")));
        }
        if (timeline.getTrack("fogColor").hasKeyframes()) {
            float[] c = timeline.getValue("fogColor");
            params.setFogColor(Math.max(0f, c[0]), Math.max(0f, c[1]), Math.max(0f, c[2]));
        }
        if (timeline.getTrack("fogScattering").hasKeyframes()) {
            params.setFogScattering(Math.max(-0.95f, Math.min(0.95f, timeline.<Float>getValue("fogScattering"))));
        }

        // Apply base hue
        if (timeline.getTrack("baseHue").hasKeyframes()) {
            float[] hue = timeline.getValue("baseHue");
            params.materialHue(hue[0], hue[1], hue[2]);
        }

        // Apply erosion
        if (timeline.getTrack("erosionTime").hasKeyframes()) {
            params.setErosionTime(timeline.getValue("erosionTime"));
        }
        if (timeline.getTrack("erosionStrength").hasKeyframes()) {
            params.setErosionStrength(timeline.getValue("erosionStrength"));
        }
        if (timeline.getTrack("erosionScale").hasKeyframes()) {
            params.setErosionScale(timeline.getValue("erosionScale"));
        }

        // Apply crystallization
        if (timeline.getTrack("crystalTime").hasKeyframes()) {
            params.setCrystalTime(timeline.getValue("crystalTime"));
        }
        if (timeline.getTrack("crystalStrength").hasKeyframes()) {
            params.setCrystalStrength(timeline.getValue("crystalStrength"));
        }
        if (timeline.getTrack("crystalScale").hasKeyframes()) {
            params.setCrystalScale(timeline.getValue("crystalScale"));
        }

        // Apply moss
        if (timeline.getTrack("mossTime").hasKeyframes()) {
            params.setMossTime(timeline.getValue("mossTime"));
        }
        if (timeline.getTrack("mossStrength").hasKeyframes()) {
            params.setMossStrength(timeline.getValue("mossStrength"));
        }
        if (timeline.getTrack("mossScale").hasKeyframes()) {
            params.setMossScale(timeline.getValue("mossScale"));
        }

        // Apply ocean
        if (timeline.getTrack("oceanTime").hasKeyframes()) {
            params.setOceanTime(timeline.getValue("oceanTime"));
        }
        if (timeline.getTrack("skyTime").hasKeyframes()) {
            params.setSkyTime(timeline.getValue("skyTime"));
        }

        // Apply boolean/morph blend
        if (timeline.getTrack("boolBlend").hasKeyframes()) {
            params.setBoolBlend(timeline.getValue("boolBlend"));
        }

        // Apply fractal-specific or node graph parameters
        if (currentNodeGraphParams != null) {
            applyNodeGraphTimelineToParams();
        } else {
            applyFractalTimelineToParams(params);
        }

        // Notify UI to refresh sliders
        if (onParamsApplied != null) {
            onParamsApplied.run();
        }
    }

    /**
     * Apply fractal-specific timeline values to params via descriptors.
     */
    private void applyFractalTimelineToParams(AbstractFractalParams params) {
        String kernelName = params.getKernelName();
        List<AnimatableParameter> descriptors = params.getAnimatableParameters();

        for (AnimatableParameter desc : descriptors) {
            String trackName = desc.trackName(kernelName);
            AnimationTrack<?> track = timeline.getTrack(trackName);
            if (track != null && track.hasKeyframes()) {
                Object value = timeline.getValue(trackName);
                desc.setter().accept(value);
            }
        }
    }

    /**
     * Add keyframes for all node graph animatable parameters.
     */
    private void addNodeGraphKeyframes(double time, Easing easing) {
        for (NodeAnimInfo info : currentNodeAnimInfos) {
            for (AnimatableParameter param : info.parameters()) {
                String trackName = info.nodeName() + "." + param.name();
                Object value = param.getter().get();
                setFractalKeyframeValue(trackName, time, value, param.valueType(), easing);
            }
        }
    }

    /**
     * Add a keyframe for a single node graph track by name.
     */
    private void addNodeGraphKeyframeForTrack(String trackName, double time, Easing easing) {
        for (NodeAnimInfo info : currentNodeAnimInfos) {
            for (AnimatableParameter param : info.parameters()) {
                String tn = info.nodeName() + "." + param.name();
                if (tn.equals(trackName)) {
                    Object value = param.getter().get();
                    setFractalKeyframeValue(trackName, time, value, param.valueType(), easing);
                    return;
                }
            }
        }
    }

    /**
     * Apply node graph timeline values to params via discovered descriptors.
     */
    private void applyNodeGraphTimelineToParams() {
        for (NodeAnimInfo info : currentNodeAnimInfos) {
            for (AnimatableParameter param : info.parameters()) {
                String trackName = info.nodeName() + "." + param.name();
                AnimationTrack<?> track = timeline.getTrack(trackName);
                if (track != null && track.hasKeyframes()) {
                    Object value = timeline.getValue(trackName);
                    param.setter().accept(value);
                }
            }
        }
        // Recollect uniforms from the updated graph tree
        if (currentNodeGraphParams != null) {
            currentNodeGraphParams.updateUniforms();
        }
    }

    /**
     * Update playback state. Call this from the render loop.
     * @param now Current time in nanoseconds
     * @return true if a render is needed
     */
    public boolean updatePlayback(long now) {
        if (!timeline.isPlaying()) {
            lastPlaybackTime = 0;
            return false;
        }

        if (lastPlaybackTime == 0) {
            lastPlaybackTime = now;
            return false;
        }

        double deltaTime = (now - lastPlaybackTime) / 1_000_000_000.0;
        lastPlaybackTime = now;
        timeline.update(deltaTime);
        applyTimelineToParams();
        timelineWidget.refresh();
        return true;
    }

    /**
     * Check if animation is currently playing.
     */
    public boolean isPlaying() {
        return timeline.isPlaying();
    }

    /**
     * Set callback fired after timeline values are applied to params.
     * Used to refresh UI panel sliders during scrubbing/playback.
     */
    public void setOnParamsApplied(Runnable callback) {
        this.onParamsApplied = callback;
    }

    /**
     * Get the timeline widget for adding to the UI.
     */
    public TimelineWidget getWidget() {
        return timelineWidget;
    }

    /**
     * Get the timeline for export operations.
     */
    public Timeline getTimeline() {
        return timeline;
    }

    /**
     * Refresh the timeline widget display.
     */
    public void refresh() {
        timelineWidget.refresh();
    }

    // ========================================================================
    // Animation Save/Load Support
    // ========================================================================

    /**
     * Export timeline to AnimationConfig for saving.
     * Returns null if no keyframes exist.
     */
    public FractalConfig.AnimationConfig exportAnimation() {
        // Check if any track has keyframes
        boolean hasKeyframes = false;
        for (var track : timeline.getTracks()) {
            if (track.hasKeyframes()) {
                hasKeyframes = true;
                break;
            }
        }
        if (!hasKeyframes) {
            return null;
        }

        FractalConfig.AnimationConfig config = new FractalConfig.AnimationConfig();
        config.duration = timeline.getDuration();
        config.frameRate = timeline.getFrameRate();
        config.looping = timeline.isLooping();

        for (var track : timeline.getTracks()) {
            if (!track.hasKeyframes()) continue;

            FractalConfig.TrackConfig trackConfig = new FractalConfig.TrackConfig();
            trackConfig.name = track.getName();
            trackConfig.valueType = track.getValueType().getSimpleName();
            trackConfig.defaultValue = convertValueForJson(track.getDefaultValue());
            trackConfig.splineInterpolation = track.isSplineInterpolation();

            for (var keyframe : track.getKeyframes()) {
                FractalConfig.KeyframeConfig kfConfig = new FractalConfig.KeyframeConfig();
                kfConfig.time = keyframe.getTime();
                kfConfig.value = convertValueForJson(keyframe.getValue());
                kfConfig.easing = keyframe.getEasing().name();
                trackConfig.keyframes.add(kfConfig);
            }

            config.tracks.add(trackConfig);
        }

        return config;
    }

    /**
     * Import animation from AnimationConfig.
     */
    public void importAnimation(FractalConfig.AnimationConfig config) {
        // A scene saved without an animation has none: the keyframes of the scene before it
        // would otherwise stay, move this one on Play and be saved with it.
        if (config == null) config = new FractalConfig.AnimationConfig();

        // Clear existing keyframes but keep track definitions. Each track goes back to its own interpolation
        // (the camera's curve, a straight line for the others): the curves of the film loaded before would
        // otherwise stay on the tracks this scene leaves empty, and the next keyframes set by hand follow them.
        for (var track : timeline.getTracks()) {
            track.clear();
            track.setSplineInterpolation(SPLINE_BY_DEFAULT.contains(track.getName()));
        }

        // Apply timeline settings
        timeline.setDuration(config.duration);
        timeline.setFrameRate(config.frameRate);
        timeline.setLooping(config.looping);

        // Import tracks
        for (FractalConfig.TrackConfig trackConfig : config.tracks) {
            var track = timeline.getTrack(trackConfig.name);
            if (track == null) {
                // Create track if it doesn't exist (handles fractal tracks from saved files)
                Class<?> valueType = getTypeFromName(trackConfig.valueType);
                if (valueType == null) continue;
                track = createTrackForType(trackConfig.name, valueType, trackConfig.defaultValue);
            }

            // Import keyframes
            for (FractalConfig.KeyframeConfig kfConfig : trackConfig.keyframes) {
                Easing easing = Easing.LINEAR;
                try {
                    easing = Easing.valueOf(kfConfig.easing);
                } catch (IllegalArgumentException ignored) {}

                Object value = convertValueFromJson(kfConfig.value, track.getValueType());
                setKeyframeTyped(track, kfConfig.time, value, easing);
            }

            // Restore spline interpolation flag
            track.setSplineInterpolation(trackConfig.splineInterpolation);
        }

        // Re-sync the fractal tracks display after import
        AbstractFractalParams params = paramsSupplier.get();
        if (params instanceof NodeGraphParams ngp) {
            onNodeGraphChanged(ngp);
        } else if (params != null) {
            onFractalTypeChanged(params.getType(), params);
        }

        // A scene without a film has nothing to play. Left playing, the timeline ran its empty seconds, the
        // viewport kept in its moving preview all that time and the Play button on Pause.
        if (!hasKeyframes()) timeline.pause();
        // A film loaded while another plays goes on from its own beginning: the clock must not count against it
        // the time its loading took.
        lastPlaybackTime = 0;
        timeline.setCurrentTime(0);
        timelineWidget.refresh();
    }

    /**
     * Check if timeline has any keyframes.
     */
    public boolean hasKeyframes() {
        for (var track : timeline.getTracks()) {
            if (track.hasKeyframes()) return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private <T> AnimationTrack<T> createTrackForType(String name, Class<?> valueType, Object defaultValue) {
        Object converted = convertValueFromJson(defaultValue, valueType);
        return (AnimationTrack<T>) timeline.createTrack(name, (Class<T>) valueType, (T) converted);
    }

    @SuppressWarnings("unchecked")
    private <T> void setKeyframeTyped(AnimationTrack<?> track, double time, Object value, Easing easing) {
        ((AnimationTrack<Object>) track).setKeyframe(time, value, easing);
    }

    private Object convertValueForJson(Object value) {
        if (value instanceof float[] arr) {
            // Convert float[] to List<Double> for JSON
            java.util.List<Double> list = new java.util.ArrayList<>();
            for (float v : arr) {
                list.add((double) v);
            }
            return list;
        }
        if (value instanceof double[] arr) {
            return java.util.Arrays.stream(arr).boxed().toList();
        }
        return value;
    }

    private Object convertValueFromJson(Object value, Class<?> targetType) {
        if (targetType == double[].class && value instanceof java.util.List<?> list) {
            return list.stream().mapToDouble(v -> ((Number) v).doubleValue()).toArray();
        }
        if (targetType == float[].class && value instanceof java.util.List<?> list) {
            float[] arr = new float[list.size()];
            for (int i = 0; i < list.size(); i++) {
                arr[i] = ((Number) list.get(i)).floatValue();
            }
            return arr;
        } else if (targetType == Float.class && value instanceof Number n) {
            return n.floatValue();
        } else if (targetType == Double.class && value instanceof Number n) {
            return n.doubleValue();
        } else if (targetType == Integer.class && value instanceof Number n) {
            return n.intValue();
        }
        return value;
    }

    private Class<?> getTypeFromName(String typeName) {
        return switch (typeName) {
            case "Float" -> Float.class;
            case "Double" -> Double.class;
            case "Integer" -> Integer.class;
            case "float[]" -> float[].class;
            case "double[]" -> double[].class;
            default -> null;
        };
    }
}
