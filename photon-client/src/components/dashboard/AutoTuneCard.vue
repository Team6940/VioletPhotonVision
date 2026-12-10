<script setup lang="ts">
import IconCheckCircle from "~icons/mdi/check-circle";
import IconCircleOutline from "~icons/mdi/circle-outline";
import IconProgressClock from "~icons/mdi/progress-clock";
import { useStateStore } from "@/stores/StateStore";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { computed, ref } from "vue";

const weight = ref(0.5);
const evalFrames = ref(10);
// Opt-in: nothing is tuned until the user ticks it, so an accidental run never touches camera
// controls or pipeline settings the user did not ask about.
const selected = ref<string[]>([]);

const progress = computed(() => useStateStore().autoTuneProgress[useStateStore().currentCameraUniqueName]);
const running = computed(() => progress.value?.running ?? false);
const stageIndex = computed(() => progress.value?.stageIndex ?? 0);

// Mirrors the fixed schedule in PipelineAutoTuner.beginStage(). Order matters.
const stages = [
  {
    title: "1. Focus",
    detail: "Sharpen the image first - exposure, gain and blur. Focus is available on every frame."
  },
  {
    title: "2. Focus + Detections",
    detail: "Blend both signals so detection settings start contributing without losing image quality."
  },
  {
    title: "3. Detections",
    detail: "Optimise purely for detections per frame - the number that actually matters."
  }
];

interface TunableParam {
  name: string;
  label: string;
  tooltip: string;
  min: number;
  max: number;
  step: number;
  /** Rendered as a switch instead of a slider: the backend treats it as 0/1. */
  isBoolean?: boolean;
}

const cameraSettings = useCameraSettingsStore();

// Presentation only: which human label and tooltip to show. The list itself, its bounds and its
// steps all come down from the backend with the camera settings.
const PARAM_TEXT: Record<string, { label: string; tooltip: string }> = {
  decimate: {
    label: "Decimate",
    tooltip: "Reduces image resolution before detection, trading range for FPS"
  },
  blur: {
    label: "Blur",
    tooltip: "Gaussian blur applied before detection; suppresses noise at the cost of fine detail"
  },
  numIterations: { label: "Iterations", tooltip: "Pose estimation iterations. More is slower but smoother" },
  hammingDist: { label: "Hamming Distance", tooltip: "Bit errors tolerated when decoding a tag" },
  decisionMargin: {
    label: "Decision Margin",
    tooltip: "Minimum decoding quality score. Higher rejects more false positives"
  },
  refineEdges: { label: "Refine Edges", tooltip: "Re-fits tag corners at sub-pixel accuracy" },
  cameraBrightness: { label: "Brightness", tooltip: "Camera brightness control" },
  cameraExposureRaw: {
    label: "Exposure",
    tooltip: "Raw exposure. Lower values shorten the exposure and are usually sharper"
  },
  cameraGain: { label: "Gain", tooltip: "Analogue gain. Raises brightness but also noise" }
};

const availableParams = computed<TunableParam[]>(() =>
  (cameraSettings.currentCameraSettings.autoTuneParams ?? []).map((param) => ({
    name: param.name,
    label: PARAM_TEXT[param.name]?.label ?? param.name,
    tooltip: PARAM_TEXT[param.name]?.tooltip ?? "",
    min: param.min,
    max: param.max,
    step: param.step > 0 ? param.step : 1,
    isBoolean: param.type === "BOOLEAN"
  }))
);

const allSelected = computed(
  () => availableParams.value.length > 0 && selected.value.length === availableParams.value.length
);

const isTuning = (name: string) => running.value && progress.value?.currentParam === name;

/**
 * While a tune is running the slider shows what the tuner has applied to the live settings, so it
 * moves along with the search instead of waiting for the final result.
 */
const valueOf = (name: string): number => {
  const live = progress.value?.currentValues?.[name];
  if (running.value && live !== undefined) return live;

  const stored = (cameraSettings.currentPipelineSettings as unknown as Record<string, number>)[name];
  return typeof stored === "number" ? stored : 0;
};

const setValue = (param: TunableParam, value: number) => {
  if (running.value) return;
  cameraSettings.changeCurrentPipelineSetting({ [param.name]: param.isBoolean ? value >= 0.5 : value }, false);
};

const toggle = (name: string, checked: boolean) => {
  const without = selected.value.filter((n) => n !== name);
  selected.value = checked ? [...without, name] : without;
};

const toggleAll = () => {
  selected.value = allSelected.value ? [] : availableParams.value.map((p) => p.name);
};

const stageIcon = (index: number) => {
  if (progress.value && stageIndex.value > index + 1) return IconCheckCircle;
  if (running.value && stageIndex.value === index + 1) return IconProgressClock;
  return IconCircleOutline;
};

const start = () => {
  useStateStore().sendAutoTuneRequest({
    weight: weight.value,
    params: selected.value,
    evalFrames: evalFrames.value,
    maxTotalFrames: 6000,
    maxPasses: 1
  });
};

const cancel = () => useStateStore().sendAutoTuneCancel();
</script>

<template>
  <pv-card class="mt-4">
    <div class="pb-2 text-base font-semibold">Auto Tune</div>
    <div class="text-pv-on-background/60 pb-3 text-sm">
      Runs in three stages, moving from a dense signal to the one that matters. Tune the parameters you tick; cancel
      restores every value.
    </div>

    <div class="pb-2">
      <div
        v-for="(stage, index) in stages"
        :key="stage.title"
        class="mb-2 flex items-start gap-2 rounded-lg p-2"
        :class="running && stageIndex === index + 1 ? 'bg-pv-primary/10' : ''"
      >
        <pv-icon
          class="mt-1"
          size="small"
          :icon="stageIcon(index)"
          :color="running && stageIndex === index + 1 ? 'primary' : undefined"
        />
        <div>
          <div class="text-sm font-medium">{{ stage.title }}</div>
          <div class="text-pv-on-background/60 text-xs">{{ stage.detail }}</div>
        </div>
      </div>
    </div>

    <pv-slider
      v-model="weight"
      label="Stage 2: Favor Detections"
      tooltip="0 favours the focus score, 1 favours detections per frame. Only affects the blended middle stage."
      :min="0"
      :max="1"
      :step="0.05"
      :disabled="running"
      :slider-cols="8"
    />

    <pv-slider
      v-model="evalFrames"
      label="Frames per Candidate"
      tooltip="Averaging window for each trial value. Too small and the tuner chases measurement noise"
      :min="5"
      :max="100"
      :step="5"
      :disabled="running"
      :slider-cols="8"
    />

    <div class="flex items-baseline justify-between pb-1">
      <div class="text-sm font-semibold">Parameters to adjust</div>
      <pv-button variant="text" :disabled="running" @click="toggleAll">
        {{ allSelected ? "Clear all" : "Select all" }}
      </pv-button>
    </div>
    <div class="text-pv-on-background/60 pb-2 text-xs">
      Tick a parameter to tune it. Only ticked parameters are read or written, so an unticked camera control is never
      touched. {{ selected.length }} of {{ availableParams.length }} selected.
    </div>

    <div class="flex flex-col gap-1">
      <div
        v-for="param in availableParams"
        :key="param.name"
        class="flex items-center gap-3 rounded-lg px-2 transition-colors"
        :class="isTuning(param.name) ? 'bg-pv-primary/10 ring-pv-primary/60 ring-1' : ''"
      >
        <pv-checkbox
          :model-value="selected.includes(param.name)"
          :disabled="running"
          :label="`Tune ${param.label}`"
          @update:model-value="(checked: boolean | undefined) => toggle(param.name, checked === true)"
        />

        <div class="min-w-0 flex-1">
          <pv-switch
            v-if="param.isBoolean"
            :model-value="valueOf(param.name) >= 0.5"
            :label="param.label"
            :tooltip="param.tooltip"
            :disabled="running"
            :switch-cols="4"
            @update:model-value="(checked: boolean | undefined) => setValue(param, checked ? 1 : 0)"
          />
          <pv-slider
            v-else
            :model-value="valueOf(param.name)"
            :label="param.label"
            :tooltip="param.tooltip"
            :min="param.min"
            :max="Math.max(param.max, param.min + param.step)"
            :step="param.step"
            :disabled="running"
            :slider-cols="4"
            @update:model-value="(value: number) => setValue(param, value)"
          />
        </div>
      </div>
    </div>

    <div class="mt-4 flex justify-end gap-2">
      <pv-button variant="text" :disabled="!running" @click="cancel">Cancel</pv-button>
      <pv-button variant="primary" :disabled="running || selected.length === 0" @click="start">Auto Tune</pv-button>
    </div>

    <template v-if="progress">
      <hr class="my-4 w-full border-t border-white/10" />
      <div class="text-sm">
        <span class="text-pv-on-background/60">Stage:</span>
        {{ progress.stageIndex }} / {{ progress.stageCount }}
        <span class="text-pv-on-background/60 ml-4">Objective:</span> {{ progress.objective }}
        <span class="text-pv-on-background/60 ml-4">Phase:</span> {{ progress.phase }}
      </div>
      <div class="text-sm">
        <span class="text-pv-on-background/60">Tuning:</span>
        {{ progress.currentParam || "-" }} = {{ progress.candidateValue }}
        <span class="text-pv-on-background/60 ml-4">Best:</span> {{ progress.bestObjective.toFixed(3) }}
      </div>
      <div class="text-sm">
        <span class="text-pv-on-background/60">Frames:</span>
        {{ progress.framesUsed }} / {{ progress.maxFrames }}
      </div>
    </template>
  </pv-card>
</template>
