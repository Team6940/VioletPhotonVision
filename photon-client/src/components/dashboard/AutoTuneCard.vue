<script setup lang="ts">
import IconCheckCircle from "~icons/mdi/check-circle";
import IconCircleOutline from "~icons/mdi/circle-outline";
import IconProgressClock from "~icons/mdi/progress-clock";
import { useStateStore } from "@/stores/StateStore";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { WebsocketPipelineType } from "@/types/WebsocketDataTypes";
import { computed, ref } from "vue";

const weight = ref(0.5);
const evalFrames = ref(10);
// Opt-in: nothing is tuned until the user ticks it, so an accidental run never touches camera
// controls or pipeline settings the user did not ask about.
const selected = ref<string[]>([]);

const progress = computed(() => useStateStore().autoTuneProgress[useStateStore().currentCameraUniqueName]);
const running = computed(() => progress.value?.running ?? false);
const stageIndex = computed(() => progress.value?.stageIndex ?? 0);

const isAprilTag = computed(
  () => useCameraSettingsStore().currentWebsocketPipelineType === WebsocketPipelineType.AprilTag
);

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
}

// Mirrors AutoTuneParam.forPipeline() in the backend. Keep the two lists in step.
const availableParams = computed<TunableParam[]>(() => {
  const ret: TunableParam[] = [];

  if (isAprilTag.value) {
    ret.push(
      { name: "decimate", label: "Decimate" },
      { name: "blur", label: "Blur" },
      { name: "numIterations", label: "Iterations" },
      { name: "hammingDist", label: "Hamming Distance" },
      { name: "decisionMargin", label: "Decision Margin" },
      { name: "refineEdges", label: "Refine Edges" }
    );
  }

  ret.push({ name: "cameraBrightness", label: "Brightness" }, { name: "cameraExposureRaw", label: "Exposure" });
  if (useCameraSettingsStore().gainSupported) {
    ret.push({ name: "cameraGain", label: "Gain" });
  }

  return ret;
});

const allSelected = computed(
  () => availableParams.value.length > 0 && selected.value.length === availableParams.value.length
);

const toggle = (name: string) => {
  selected.value = selected.value.includes(name) ? selected.value.filter((n) => n !== name) : [...selected.value, name];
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
      Click a parameter to tick it. Only ticked parameters are read or written, so an unticked camera control is never
      touched. {{ selected.length }} of {{ availableParams.length }} selected.
    </div>
    <div class="flex flex-wrap gap-2">
      <pv-chip
        v-for="param in availableParams"
        :key="param.name"
        :color="selected.includes(param.name) ? 'primary' : 'surface'"
        :class="running ? 'pointer-events-none opacity-50' : 'cursor-pointer'"
        @click="toggle(param.name)"
      >
        {{ param.label }}
      </pv-chip>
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
