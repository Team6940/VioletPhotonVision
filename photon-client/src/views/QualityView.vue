<script setup lang="ts">
import DetectionStabilityCard from "@/components/quality/DetectionStabilityCard.vue";
import { useStateStore } from "@/stores/StateStore";
</script>

<template>
  <div class="p-3">
    <pv-alert
      v-if="!useStateStore().backendConnected"
      class="mb-3"
      color="warning"
      variant="tonal"
      text="Not connected to the backend. Measurements require a live camera feed."
    />
    <DetectionStabilityCard />
  </div>
</template>
