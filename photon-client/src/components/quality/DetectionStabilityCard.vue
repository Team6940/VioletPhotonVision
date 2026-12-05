<script setup lang="ts">
import { useStateStore } from "@/stores/StateStore";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { WebsocketPipelineType } from "@/types/WebsocketDataTypes";
import { computed } from "vue";

const state = computed(() => useStateStore().detectionStability[useStateStore().currentCameraUniqueName]);

const running = computed(() => state.value?.running ?? false);
const frameCount = computed(() => state.value?.frameCount ?? 0);
const totalDetections = computed(() => state.value?.totalDetections ?? 0);
const dpf = computed(() => state.value?.detectedPerFrame ?? 0);

const perTag = computed(() => {
  const raw = state.value?.perTag ?? {};
  // The backend keys this map by tag ID; JSON turns the keys into strings.
  return Object.entries(raw)
    .map(([id, value]) => ({ id: Number(id), dpf: value }))
    .sort((a, b) => a.id - b.id);
});

const isAprilTag = computed(
  () => useCameraSettingsStore().currentWebsocketPipelineType === WebsocketPipelineType.AprilTag
);

const send = (command: "start" | "stop" | "reset") =>
  useStateStore().sendStabilityCommand(command, useStateStore().currentCameraUniqueName);
</script>

<template>
  <pv-card class="mb-3">
    <div class="pb-2 text-base font-semibold">Detection Stability Measurement</div>
    <div class="text-pv-on-background/60 pb-3 text-sm">
      Accumulates detections over time and reports how many are found per frame (DpF). Higher and steadier is better; a
      tag whose DpF is well below 1 is being missed on some frames.
    </div>

    <div class="flex flex-wrap items-center gap-3 pb-4">
      <pv-button variant="primary" :disabled="running" @click="send('start')">Start</pv-button>
      <pv-button variant="passive" :disabled="!running" @click="send('stop')">Stop</pv-button>
      <pv-button variant="text" :disabled="running || frameCount === 0" @click="send('reset')">Reset</pv-button>
      <pv-chip v-if="running" color="success">Measuring</pv-chip>
    </div>

    <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
      <div>
        <div class="text-pv-on-background/60 text-xs">Detected per Frame</div>
        <div class="text-3xl font-semibold">{{ dpf.toFixed(3) }}</div>
      </div>
      <div>
        <div class="text-pv-on-background/60 text-xs">Frames</div>
        <div class="text-3xl font-semibold">{{ frameCount }}</div>
      </div>
      <div>
        <div class="text-pv-on-background/60 text-xs">Total Detections</div>
        <div class="text-3xl font-semibold">{{ totalDetections }}</div>
      </div>
    </div>

    <template v-if="isAprilTag">
      <hr class="my-4 w-full border-t border-white/10" />
      <div class="pb-2 text-sm font-semibold">Detected per Frame by Tag ID</div>
      <div v-if="perTag.length === 0" class="text-pv-on-background/60 text-sm">
        No tags seen yet. Start a measurement with tags in view.
      </div>
      <pv-table v-else>
        <thead>
          <tr>
            <th class="text-left">Tag ID</th>
            <th class="text-left">DpF</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="tag in perTag" :key="tag.id">
            <td>{{ tag.id }}</td>
            <td>{{ tag.dpf.toFixed(3) }}</td>
          </tr>
        </tbody>
      </pv-table>
    </template>
  </pv-card>
</template>
