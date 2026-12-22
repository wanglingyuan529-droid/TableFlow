import { apiRequest } from './api'
import type { Feature } from './types'

export interface RequirementsContext {
  partySize: number | null
  required: Feature[]
  preferred: Feature[]
  note: string
}

export interface RequirementsDraft extends RequirementsContext {
  questions: string[]
  warnings: string[]
}

export function identifyRequirements(
  message: string,
  context: RequirementsContext,
  pendingQuestions: string[],
  signal: AbortSignal,
): Promise<RequirementsDraft> {
  return apiRequest('/api/staff/ai/requirements', 'POST',
    { message, context, pendingQuestions }, undefined, undefined, signal)
}
