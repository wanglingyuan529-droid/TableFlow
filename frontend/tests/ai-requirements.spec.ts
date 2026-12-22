import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
import type { Feature, TicketView } from '../src/lib/types'

const serviceDay = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
}).format(Date.now())

function ticket(id: string, number: string, partySize: number): TicketView {
  return {
    id, number, partySize, businessDate: serviceDay, category: partySize > 4 ? 'C' : 'A',
    required: [], preferred: [], note: '', status: 'WAITING', createdAt: new Date().toISOString(),
    calledAt: null, holdUntil: null, seatedAt: null, departedAt: null, tableCode: null, tableCodes: [],
    replacedBy: null, aheadCount: 0,
  }
}

async function staffFixture(page: Page) {
  const tickets = [ticket('first', 'C001', 5), ticket('second', 'A001', 2)]
  await page.route('**/api/staff/board', route => route.fulfill({
    json: { tables: [], tickets, recentNoShows: [], linkedTables: [], mergeGroups: [], serverTime: new Date().toISOString() },
  }))
  await page.route('**/api/staff/tickets/*/table-options', route => route.fulfill({
    json: { tables: [], recommended: [], merge: null },
  }))
  await page.route('**/api/staff/tickets/first', route => {
    if (route.request().method() === 'PATCH') {
      const data = route.request().postDataJSON() as { required: Feature[]; preferred: Feature[] }
      tickets[0] = { ...tickets[0], ...data }
    }
    return route.fulfill({ json: { ticket: tickets[0], accessToken: 'browser-test' } })
  })
  await page.route('**/api/events', route => route.fulfill({
    contentType: 'text/event-stream', body: 'retry: 60000\nevent: ready\ndata: {}\n\n',
  }))
  await page.goto('/')
  return tickets
}

async function openAssistant(page: Page, number: string) {
  await page.locator('.queue-panel button').filter({ hasText: number }).click()
  await page.getByText('AI 迎宾助手', { exact: true }).click()
  return page.locator('.requirements-assistant')
}

test('AI 草稿支持追问与改口，迎宾员确认后才保存需求', async ({ page }) => {
  test.skip(process.env.TABLEFLOW_E2E !== '1', '请先启动完整应用。')
  const tickets = await staffFixture(page)
  const replies = [
    { partySize: null, required: [], preferred: ['WINDOW'], note: '需要婴儿车空间', questions: ['总共是五位还是六位？'], warnings: [] },
    { partySize: 5, required: [], preferred: ['AWAY_FROM_ENTRANCE'], note: '需要婴儿车空间', questions: [], warnings: [] },
  ]
  const requests: Array<{ context: { partySize: number | null }; pendingQuestions: string[] }> = []
  await page.route('**/api/staff/ai/requirements', route => {
    requests.push(route.request().postDataJSON())
    return route.fulfill({ json: replies[requests.length - 1] })
  })

  const assistant = await openAssistant(page, 'C001')
  await assistant.getByRole('textbox').fill('我们五位，带个孩子，推着婴儿车，最好靠窗')
  await assistant.getByRole('button', { name: '识别需求' }).click()
  await expect(assistant.getByText('总共是五位还是六位？')).toBeVisible()
  await expect(assistant.getByRole('button', { name: '核对并修改需求' })).toHaveCount(0)
  await assistant.getByRole('textbox').fill('总共五个人，靠窗无所谓，离门口远点')
  await assistant.getByRole('button', { name: '识别需求' }).click()
  await expect(assistant.getByText('远离入口')).toBeVisible()
  expect(requests[1]).toMatchObject({ context: { partySize: null }, pendingQuestions: ['总共是五位还是六位？'] })
  expect(tickets[0].required).toEqual([])

  await assistant.getByRole('button', { name: '核对并修改需求' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByText('位置偏好和备注').click()
  await expect(dialog.getByRole('button', { name: '远离入口', exact: true })).toHaveAttribute('aria-pressed', 'true')
  await expect(dialog.getByRole('textbox', { name: '备注（选填）' })).toHaveValue('需要婴儿车空间')
  expect(tickets[0].required).toEqual([])
  await dialog.getByRole('button', { name: '保存需求' }).click()
  await expect(dialog).toHaveCount(0)
  expect(tickets[0].required).toEqual([])
  expect(tickets[0].note).toContain('婴儿车')
})

test('AI 失败可手填，切换顾客后丢弃迟到的草稿', async ({ page }) => {
  test.skip(process.env.TABLEFLOW_E2E !== '1', '请先启动完整应用。')
  await staffFixture(page)
  let complete: () => void = () => undefined
  const delayed = new Promise<void>(resolve => { complete = resolve })
  let requestCount = 0
  await page.route('**/api/staff/ai/requirements', async route => {
    requestCount++
    if (requestCount === 1) {
      await route.fulfill({ status: 503, json: { code: 'AI_NOT_CONFIGURED', message: '尚未配置 DeepSeek。' } })
      return
    }
    await delayed
    await route.fulfill({
      json: { partySize: 5, required: ['STROLLER_SPACE'], preferred: [], questions: [], warnings: [] },
    }).catch(() => undefined)
  })

  const assistant = await openAssistant(page, 'C001')
  const input = assistant.getByRole('textbox')
  await input.fill('五个人，推着婴儿车')
  await assistant.getByRole('button', { name: '识别需求' }).click()
  await expect(assistant.getByRole('alert')).toContainText('可手动填写或重新识别')
  await expect(input).toHaveValue('五个人，推着婴儿车')
  await page.getByRole('button', { name: '修改需求', exact: true }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.getByRole('dialog').getByRole('button', { name: '返回' }).click()
  await assistant.getByRole('button', { name: '识别需求' }).click()
  await expect(assistant.getByText('正在请求 DeepSeek')).toBeVisible()
  await expect.poll(() => requestCount).toBe(2)
  await openAssistant(page, 'A001')
  complete()
  await expect(assistant.getByRole('textbox')).toHaveValue('')
  await expect(assistant.getByRole('button', { name: '核对并修改需求' })).toHaveCount(0)
})
