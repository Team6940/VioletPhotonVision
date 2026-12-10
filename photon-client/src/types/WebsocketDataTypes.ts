import type {
  CameraCalibrationResult,
  GeneralSettings,
  LightingSettings,
  LogLevel,
  MetricData,
  NetworkSettings,
  PVCameraInfo,
  QuirkyCamera,
  StreamPreviewSettings,
  VsmState
} from "@/types/SettingTypes";
import type { ActivePipelineSettings } from "@/types/PipelineTypes";
import type { Field, PipelineResult } from "@/types/PhotonTrackingTypes";

export interface WebsocketLogMessage {
  logMessage: {
    logLevel: LogLevel;
    logMessage: string;
  };
}
export interface WebsocketSettingsUpdate {
  general: Required<GeneralSettings>;
  lighting: Required<LightingSettings>;
  networkSettings: NetworkSettings;
  field: Field;
  streamPreview: StreamPreviewSettings;
}

// Companion to PipelineAutoTuner in Java
export interface AutoTuneProgress {
  running: boolean;
  phase: "IDLE" | "BASELINE" | "EVAL" | "DONE";
  /** Which objective the current stage is optimising. */
  objective: "DPF" | "FOCUS" | "WEIGHTED";
  /** 1-based index of the current stage. */
  stageIndex: number;
  stageCount: number;
  currentParam: string;
  candidateValue: number;
  bestObjective: number;
  framesUsed: number;
  maxFrames: number;
  pass: number;
  maxPasses: number;
  currentValues: Record<string, number>;
}

// Companion to DetectionStabilityMeasurer in Java
export interface DetectionStabilityState {
  running: boolean;
  frameCount: number;
  totalDetections: number;
  /** Total detections divided by total frames. */
  detectedPerFrame: number;
  /** Tag ID to fraction of frames in which that tag was detected. */
  perTag: Record<number, number>;
}

// Companion to UICameraRawProperty in Java: a driver control with no dedicated PhotonVision setting
export interface UiCameraRawProperty {
  name: string;
  kind: "BOOLEAN" | "INTEGER" | "ENUM" | "STRING" | "NONE";
  min: number;
  max: number;
  step: number;
  defaultValue: number;
  value: number;
  choices: string[];
}

/** One parameter Auto Tune may move; the backend decides the list and its bounds. */
export interface UiAutoTuneParam {
  name: string;
  type: "INT" | "DOUBLE" | "BOOLEAN";
  min: number;
  max: number;
  step: number;
}

export interface WebsocketNumberPair {
  first: number;
  second: number;
}

export type WebsocketVideoFormat = {
  fps: number;
  height: number;
  width: number;
  pixelFormat: string;
  index?: number;
  diagonalFOV?: number;
  horizontalFOV?: number;
  verticalFOV?: number;
  standardDeviation?: number;
  mean?: number;
}[];

// Companion to UICameraConfiguration in Java
export interface WebsocketCameraSettingsUpdate {
  cameraPath: string;
  calibrations: CameraCalibrationResult[];
  currentPipelineIndex: number;
  currentPipelineSettings: ActivePipelineSettings;
  fov: number;
  inputStreamPort: number;
  isFovConfigurable: boolean;
  isCSICamera: boolean;
  nickname: string;
  uniqueName: string;
  outputStreamPort: number;
  pipelineNicknames: string[];
  videoFormatList: WebsocketVideoFormat;
  cameraQuirks: QuirkyCamera;
  minExposureRaw: number;
  maxExposureRaw: number;
  minWhiteBalanceTemp: number;
  maxWhiteBalanceTemp: number;
  gainSupported: boolean;
  minGain: number;
  maxGain: number;
  advancedProperties: UiCameraRawProperty[];
  autoTuneParams: UiAutoTuneParam[];
  matchedCameraInfo: PVCameraInfo;
  fpsLimit: number;
  isEnabled: boolean;
  isConnected: boolean;
  hasConnected: boolean;
  mismatch: boolean;
}
export interface WebsocketNTUpdate {
  connected: boolean;
  address?: string;
  clients?: number;
}

// key is the index of the camera, value is that camera's result
export type WebsocketPipelineResultUpdate = Record<string, PipelineResult>;

export interface WebsocketCalibrationData {
  patternWidth: number;
  boardType: number;
  hasEnough: boolean;
  count: number;
  minCount: number;
  videoModeIndex: number;
  patternHeight: number;
  squareSizeMm: number;
  markerSizeMm: number;
  autoCalibrate?: boolean;
  movedFarEnough?: boolean | null;
}

export interface IncomingWebsocketData {
  log?: WebsocketLogMessage;
  settings?: WebsocketSettingsUpdate;
  cameraSettings?: WebsocketCameraSettingsUpdate[];
  ntConnectionInfo?: WebsocketNTUpdate;
  metrics?: Required<MetricData>;
  updatePipelineResult?: WebsocketPipelineResultUpdate;
  networkInfo?: {
    possibleRios: string[];
    deviceIps: string[];
  };
  mutatePipelineSettings?: Partial<ActivePipelineSettings>;
  cameraUniqueName?: string; // Sent when mutating pipeline settings to check against currently active
  calibrationData?: WebsocketCalibrationData;
  visionSourceManager?: VsmState;
  detectionStability?: Record<string, DetectionStabilityState>;
  autoTuneProgress?: Record<string, AutoTuneProgress>;
}

export enum WebsocketPipelineType {
  FocusCamera = -3,
  Calib3d = -2,
  DriverMode = -1,
  Reflective = 0,
  ColoredShape = 1,
  AprilTag = 2,
  Aruco = 3,
  ObjectDetection = 4
}
