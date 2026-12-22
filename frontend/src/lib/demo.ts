import { apiRequest } from './api'

export type DemoScenario = 'classroom' | 'peak'
export type DemoSpeed = 1 | 10 | 60 | 120

export interface DemoStatus {
  enabled: boolean
  scenario: DemoScenario | null
  serverTime: string
  running: boolean
  speed: DemoSpeed
}

const route = '/api/staff/demo'

export const demoStatus = () => apiRequest<DemoStatus>(route)
export const resetDemo = (scenario: DemoScenario, key?: string) =>
  apiRequest<DemoStatus>(route + '/reset', 'POST', { scenario, confirm: 'RESET_DEMO' }, undefined, key)
export const controlDemo = (running: boolean, speed: DemoSpeed, key?: string) =>
  apiRequest<DemoStatus>(route + '/control', 'POST', { running, speed }, undefined, key)
export const advanceDemo = (minutes: number, key?: string) =>
  apiRequest<DemoStatus>(route + '/advance', 'POST', { minutes }, undefined, key)
export const demoArrivals = (count: number, key?: string) =>
  apiRequest<DemoStatus>(route + '/arrivals', 'POST', { count }, undefined, key)
