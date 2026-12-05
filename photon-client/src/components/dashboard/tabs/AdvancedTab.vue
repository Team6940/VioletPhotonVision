<script setup lang="ts">
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { useStateStore } from "@/stores/StateStore";
import { useCustomBreakpoints } from "@/lib/Breakpoints";
import { computed } from "vue";

const breakpoints = useCustomBreakpoints();
const mdAndDown = breakpoints.smallerOrEqual("md");
const interactiveCols = computed(() =>
  mdAndDown.value && (!useStateStore().sidebarFolded || useCameraSettingsStore().isDriverMode) ? 8 : 7
);

const properties = computed(() => useCameraSettingsStore().currentCameraSettings.advancedProperties ?? []);

const update = (name: string, value: number) => {
  const prop = properties.value.find((p) => p.name === name);
  if (prop) {
    prop.value = value;
  }
  useCameraSettingsStore().changeCameraRawProperty(name, value);
};

const enumItems = (name: string) => {
  const prop = properties.value.find((p) => p.name === name);
  if (!prop) {
    return [];
  }
  const offset = prop.min;
  return prop.choices.map((choice, i) => ({ name: choice, value: i + offset }));
};

const integerProps = computed(() => properties.value.filter((p) => p.kind === "INTEGER"));
const booleanProps = computed(() => properties.value.filter((p) => p.kind === "BOOLEAN"));
const enumProps = computed(() => properties.value.filter((p) => p.kind === "ENUM"));
</script>

<template>
  <div>
    <div v-if="properties.length === 0" class="text-pv-on-background/60 p-4 text-sm">
      This camera does not expose any additional driver controls.
    </div>
    <div v-else>
      <div class="text-pv-on-background/60 p-2 text-xs">
        These controls were discovered by scanning the camera driver. They are not interpreted by PhotonVision.
      </div>

      <template v-for="prop in booleanProps" :key="prop.name">
        <pv-switch
          :model-value="prop.value !== 0"
          :label="prop.name"
          :switch-cols="interactiveCols"
          @update:model-value="(args: boolean | undefined) => update(prop.name, args ? 1 : 0)"
        />
      </template>

      <template v-for="prop in integerProps" :key="prop.name">
        <pv-slider
          :model-value="prop.value"
          :label="prop.name"
          :min="prop.min"
          :max="prop.max"
          :step="prop.step"
          :slider-cols="interactiveCols"
          @update:model-value="(args: number) => update(prop.name, args)"
        />
      </template>

      <template v-for="prop in enumProps" :key="prop.name">
        <pv-select
          :model-value="prop.value"
          :label="prop.name"
          :items="enumItems(prop.name)"
          :select-cols="interactiveCols"
          @update:model-value="(args: number) => update(prop.name, Number(args))"
        />
      </template>
    </div>
  </div>
</template>
