import { expect, test } from '@playwright/test'
import type { APIRequestContext, Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

async function post(api: APIRequestContext, route: string, data?: object) {
  const response = await api.post(route, { data, headers: { 'Idempotency-Key': randomUUID() } })
  expect(response.ok(), await response.text()).toBeTruthy()
  return response.json()
}

async function changeNumber(page: Page, increaseBy: number) {
  for (let count = 0; count < increaseBy; count++) {
    await page.getByRole('button', { name: '增加一人', exact: true }).click()
  }
}

test('三端完成取号、重新匹配、叫号、断线恢复及翻台', async ({ browser, request, baseURL }) => {
  test.skip(process.env.TABLEFLOW_E2E !== '1', '请在暂存的空数据库运行，详见 README。')
  const staffContext = await browser.newContext({ viewport: { width: 1366, height: 768 } })
  const screenContext = await browser.newContext({ viewport: { width: 1440, height: 810 } })
  const phoneContext = await browser.newContext({ viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true })
  const staff = await staffContext.newPage()
  const screen = await screenContext.newPage()
  const phone = await phoneContext.newPage()
  const errors: string[] = []
  for (const page of [staff, screen, phone]) {
    page.on('pageerror', error => errors.push(error.message))
  }

  // 设置待清台和不可用桌位，用业务 API 保留和离店，避免绕开状态约束。
  const previous = await post(request, '/api/staff/tickets/direct-seat', { ticket: { partySize: 5 }, tableCode: 'C02' })
  await post(request, `/api/staff/tickets/${previous.ticket.id}/depart`)
  for (const code of ['C03', 'C04']) {
    await post(request, `/api/staff/tables/${code}/disable`)
  }

  try {
    await Promise.all([staff.goto(`${baseURL}/`), screen.goto(`${baseURL}/screen`)])
    await expect(staff.getByRole('heading', { name: '迎宾工作台' })).toBeVisible()
    await expect(staff.locator('canvas').first()).toBeVisible()
    await expect(screen.getByText('暂无叫号', { exact: true })).toBeVisible()
    const qr = screen.getByRole('img', { name: '手机扫码查号二维码' })
    await expect(qr).toHaveAttribute('src', /^data:image\/png;base64,/)
    const link = screen.locator('.callboard-qr a')
    const customerUrl = await link.getAttribute('href')
    expect(customerUrl).toMatch(/^https?:\/\/(?!127\.|localhost)[^/]+\/progress$/)
    expect((await request.get(new URL('/api/staff/board', customerUrl!).href)).status()).toBe(403)
    await phone.goto(customerUrl!)
    await expect(phone.getByRole('heading', { name: '餐厅候位进度' })).toBeVisible()
    await phone.getByRole('link', { name: '取号 / 查看本机号码' }).click()
    await expect(phone.getByRole('heading', { name: '排队取号' })).toBeVisible()
    expect(await phone.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(360)

    await changeNumber(phone, 3)
    await phone.getByRole('button', { name: '确认取号' }).click()
    const numberHeading = phone.locator('.customer-pass-number')
    await expect(numberHeading).toHaveText(/^C\d{3,}$/)
    const number = await numberHeading.innerText()
    const waitingRow = staff.locator('.queue-panel button').filter({ hasText: number })
    await expect(waitingRow).toBeVisible({ timeout: 2_000 })
    await waitingRow.click()
    await expect(staff.locator('.recommendation').first()).toContainText('C01')

    await staff.getByRole('button', { name: '修改需求', exact: true }).click()
    const form = staff.getByRole('dialog')
    await form.getByText('位置偏好和备注').click()
    await form.getByRole('button', { name: '+ 婴儿车空间', exact: true }).click()
    await form.getByRole('button', { name: '靠窗', exact: true }).click()
    await form.getByRole('button', { name: '保存需求' }).click()
    await expect(staff.locator('.recommendation').first()).toContainText('C01')
    await staff.getByRole('button', { name: /C01.*空闲/ }).click()
    await expect(staff.getByRole('button', { name: '叫号', exact: true })).toBeEnabled()

    await staff.getByRole('button', { name: '查号小票', exact: true }).click()
    const pass = staff.getByRole('dialog', { name: /查号小票/ })
    await expect(pass.getByRole('img', { name: '本号码的手机查号二维码' })).toBeVisible()
    const trackingUrl = await pass.getByRole('link', { name: '打开进度页' }).getAttribute('href')
    const scan = await screenContext.newPage()
    await scan.goto(trackingUrl!)
    await expect(scan.getByRole('heading', { name: '前方还有 0 组' })).toBeVisible()
    await expect(scan.getByRole('button', { name: '取消排队' })).toHaveCount(0)
    await pass.getByRole('button', { name: '关闭', exact: true }).click()

    await staff.getByRole('button', { name: /C02.*待清台/ }).click()
    await staff.getByRole('button', { name: '完成清台', exact: true }).click()
    const best = staff.locator('.recommendation').first()
    await expect(best).toContainText('C02')
    await best.click()
    if (process.env.TABLEFLOW_E2E_SCREENSHOTS) {
      await staff.screenshot({ path: `${process.env.TABLEFLOW_E2E_SCREENSHOTS}/workbench.png` })
    }
    await staff.getByRole('button', { name: '叫号', exact: true }).click()
    await expect(screen.locator('.callboard-number')).toHaveText(number, { timeout: 2_000 })
    await expect(scan.getByRole('heading', { name: '请前往迎宾台' })).toBeVisible({ timeout: 2_000 })
    await expect(phone.getByRole('heading', { name: '请前往迎宾台' })).toBeVisible({ timeout: 2_000 })
    if (process.env.TABLEFLOW_E2E_SCREENSHOTS) {
      await screen.screenshot({ path: `${process.env.TABLEFLOW_E2E_SCREENSHOTS}/screen.png` })
      await phone.screenshot({ path: `${process.env.TABLEFLOW_E2E_SCREENSHOTS}/phone.png` })
    }

    await phoneContext.setOffline(true)
    await staff.getByRole('button', { name: '确认入座', exact: true }).click()
    await expect(screen.getByText('暂无叫号', { exact: true })).toBeVisible({ timeout: 2_000 })
    await phoneContext.setOffline(false)
    await expect(phone.getByRole('heading', { name: '已入座 C02 桌' })).toBeVisible({ timeout: 5_000 })
    await phone.reload()
    await expect(phone.locator('.customer-pass-number')).toHaveText(number)

    await staff.getByRole('button', { name: '登记离店', exact: true }).click()
    await expect(phone.getByRole('heading', { name: '已完成' })).toBeVisible({ timeout: 2_000 })
    await staff.getByRole('button', { name: '完成清台', exact: true }).click()
    await expect(staff.getByRole('button', { name: /C02.*空闲/ })).toBeVisible()
    expect(errors).toEqual([])
  } finally {
    await Promise.all([staffContext.close(), screenContext.close(), phoneContext.close()])
  }
})

test('顾客自动收到前台换发的票，大屏按呼叫先后显示多组号码', async ({ page, browser, request, baseURL }) => {
  test.skip(process.env.TABLEFLOW_E2E !== '1', '请在暂存的空数据库运行，详见 README。')
  const phoneContext = await browser.newContext({ viewport: { width: 360, height: 740 }, isMobile: true })
  const phone = await phoneContext.newPage()
  try {
    const config = await (await request.get('/api/public-config')).json()
    await phone.goto(config.customerUrl)
    await phone.getByRole('button', { name: '确认取号' }).click()
    await expect(phone.locator('.customer-pass-number')).toHaveText(/^A\d{3,}$/)
    const originalNumber = await phone.locator('.customer-pass-number').innerText()
    const board = await (await request.get('/api/staff/board')).json()
    const original = board.tickets.find((ticket: { number: string }) => ticket.number === originalNumber)
    expect(original).toBeTruthy()
    const response = await request.patch(`/api/staff/tickets/${original.id}`, {
      headers: { 'Idempotency-Key': randomUUID() },
      data: { partySize: 3, confirmCategoryChange: true },
    })
    expect(response.status()).toBe(200)
    const { ticket: replacement } = await response.json()
    await expect(phone.locator('.customer-pass-number')).toHaveText(replacement.number, { timeout: 2_000 })
    await phone.reload()
    await expect(phone.locator('.customer-pass-number')).toHaveText(replacement.number)

    await page.goto(`${baseURL}/screen`)
    await expect(page.getByText('暂无叫号', { exact: true })).toBeVisible()
    await post(request, `/api/staff/tickets/${replacement.id}/call`, { tableCode: 'B01' })
    const second = await post(request, '/api/staff/tickets', { partySize: 2 })
    await post(request, `/api/staff/tickets/${second.ticket.id}/call`, { tableCode: 'A01' })
    await expect(page.locator('.callboard-number')).toHaveText([second.ticket.number, replacement.number],
      { timeout: 2_000 })
    await expect(phone.getByRole('heading', { name: '请前往迎宾台' })).toBeVisible()
  } finally {
    await phoneContext.close()
  }
})
